package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.village.VillageSiegeEvent;

import java.util.List;
import java.util.UUID;

/**
 * Q0805: {@code net/minecraft/world/entity/ai/village/VillageSiege#tryToSetupSiege}.
 *
 * <p>Covers {@code VillageSiege.java.patch#1.1}: posting {@link VillageSiegeEvent} and aborting
 * the siege when canceled.
 */
public final class Q0805Scenario implements QuestionScenario {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000805");
    private static final UUID AIR_PLAYER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000806");

    @Override
    public String questionId() {
        return "Q0805";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        long prevDayTime = level.getDayTime();
        int surfaceY = level.getHeight(Heightmap.Types.WORLD_SURFACE, QuestionArena.ORIGIN.getX(), QuestionArena.ORIGIN.getZ());
        if (surfaceY < level.getMinBuildHeight() + 2) {
            surfaceY = QuestionArena.ORIGIN.getY();
        }
        BlockPos villagePos = new BlockPos(QuestionArena.ORIGIN.getX(), surfaceY, QuestionArena.ORIGIN.getZ());
        BlockState prevState = level.getBlockState(villagePos);
        boolean addedPoi = false;

        Holder<PoiType> homePoi = server.registryAccess()
                .registryOrThrow(Registries.POINT_OF_INTEREST_TYPE)
                .getHolderOrThrow(PoiTypes.HOME);

        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(PLAYER_UUID, "Q0805Player"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(villagePos.getX() + 0.5, villagePos.getY(), villagePos.getZ() + 0.5);

        ServerPlayer airPlayer = new ServerPlayer(server, level, new GameProfile(AIR_PLAYER_UUID, "Q0805AirPlayer"));
        airPlayer.setGameMode(GameType.SURVIVAL);
        airPlayer.setNoGravity(true);
        airPlayer.setPos(villagePos.getX() + 0.5, villagePos.getY() + 10.0, villagePos.getZ() + 0.5);

        String[] currentCase = {""};
        boolean[] cancelEvent = {false};
        int[] eventCount = {0};
        boolean groundAdded = false;
        boolean airAdded = false;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((VillageSiegeEvent event) -> {
                eventCount[0]++;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject out = new JsonObject();
                out.addProperty("case", currentCase[0]);
                out.addProperty("canceled", cancelEvent[0]);
                out.addProperty("isCancelable", event.isCancelable());
                out.addProperty("hasSiege", event.getSiege() != null);
                out.addProperty("hasLevel", event.getLevel() == level);
                out.addProperty("hasPlayer", event.getPlayer() == player || event.getPlayer() == airPlayer);
                out.addProperty("hasAttemptedPos", event.getAttemptedSpawnPos() != null);
                ctx.recordEvent("VillageSiegeEvent", out);
            });

            level.setBlock(villagePos, Blocks.RED_BED.defaultBlockState(), 2);
            if (!level.getPoiManager().exists(villagePos, holder -> holder.is(PoiTypes.HOME))) {
                level.getPoiManager().add(villagePos, homePoi);
                addedPoi = true;
            }
            level.addNewPlayer(player);
            groundAdded = true;

            // Case 1: allow VillageSiegeEvent -> setup succeeds.
            currentCase[0] = "allow";
            cancelEvent[0] = false;
            eventCount[0] = 0;
            level.getRandom().setSeed(805001L);
            boolean allowActivated = triggerSiege(level, eventCount);
            recordOutcome(ctx, "allow", allowActivated, eventCount[0], level.isVillage(villagePos));

            // Case 2: cancel VillageSiegeEvent -> setup returns false and does not spawn zombies.
            currentCase[0] = "cancel";
            cancelEvent[0] = true;
            eventCount[0] = 0;
            level.getRandom().setSeed(805001L);
            boolean cancelActivated = triggerSiege(level, eventCount);
            recordOutcome(ctx, "cancel", cancelActivated, eventCount[0], level.isVillage(villagePos));

            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            groundAdded = false;

            // Case 3: separate airborne player in same village section (never move after addNewPlayer).
            currentCase[0] = "no_spawn_pos";
            cancelEvent[0] = false;
            eventCount[0] = 0;
            level.addNewPlayer(airPlayer);
            airAdded = true;
            level.getRandom().setSeed(805002L);
            boolean airActivated = triggerSiege(level, eventCount);
            recordOutcome(ctx, "no_spawn_pos", airActivated, eventCount[0], level.isVillage(airPlayer.blockPosition()));
        } finally {
            if (airAdded) {
                level.removePlayerImmediately(airPlayer, Entity.RemovalReason.DISCARDED);
            }
            if (groundAdded) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            if (addedPoi) {
                level.getPoiManager().remove(villagePos);
            }
            level.setBlock(villagePos, prevState, 2);
            level.setDayTime(prevDayTime);
            List<Zombie> zombies = level.getEntitiesOfClass(Zombie.class, new AABB(villagePos).inflate(48.0));
            for (Zombie zombie : zombies) {
                zombie.discard();
            }
        }
    }

    private static boolean triggerSiege(ServerLevel level, int[] eventCount) {
        for (int attempt = 0; attempt < 150; attempt++) {
            VillageSiege siege = new VillageSiege();
            level.setDayTime(18000L);
            siege.tick(level, true, false);
            if (eventCount[0] > 0) {
                return true;
            }
        }
        return false;
    }

    private static void recordOutcome(ScenarioContext ctx, String caseName, boolean triggered, int eventsFired, boolean isVillage) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("triggered", triggered);
        out.addProperty("eventsFired", eventsFired);
        out.addProperty("isVillage", isVillage);
        ctx.recordReturn("VillageSiege.tryToSetupSiege", out);
    }
}
