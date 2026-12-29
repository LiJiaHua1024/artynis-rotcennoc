package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Either;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.event.entity.player.SleepingTimeCheckEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;
import java.util.function.Consumer;

/** ServerPlayer#startSleepInBed (m_7720_) with random bed, time, game mode and event decisions. */
final class ServerPlayerSleepCases implements RandomCases.CaseExecutor {
    private final MinecraftServer server;
    private final ServerLevel level;
    private final CaseRecorder rec;

    private ServerPlayer activePlayer;
    private JsonObject activeSpec;
    private long savedDayTime;

    private final Consumer<PlayerSleepInBedEvent> onSleepInBed = event -> sleepInBed(event);
    private final Consumer<SleepingTimeCheckEvent> onSleepTime = event -> sleepTime(event);

    ServerPlayerSleepCases(MinecraftServer server, ServerLevel level, CaseRecorder rec) {
        this.server = server;
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        savedDayTime = level.getDayTime();
        MinecraftForge.EVENT_BUS.addListener(onSleepInBed);
        MinecraftForge.EVENT_BUS.addListener(onSleepTime);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onSleepInBed);
        MinecraftForge.EVENT_BUS.unregister(onSleepTime);
        activePlayer = null;
        activeSpec = null;
        level.setDayTime(savedDayTime);
    }

    private void sleepInBed(PlayerSleepInBedEvent event) {
        if (activePlayer == null || event.getEntity() != activePlayer) {
            return;
        }
        boolean cancel = "cancel".equals(activeSpec.get("sleepEvent").getAsString());
        if (cancel) {
            event.setResult(Player.BedSleepingProblem.OTHER_PROBLEM);
        }
        JsonObject data = new JsonObject();
        data.addProperty("cancel", cancel);
        data.addProperty("result", event.getResultStatus() == null ? "null" : event.getResultStatus().name());
        rec.event("PlayerSleepInBedEvent", data);
    }

    private void sleepTime(SleepingTimeCheckEvent event) {
        if (activePlayer == null || event.getEntity() != activePlayer) {
            return;
        }
        Event.Result result = switch (activeSpec.get("timeEvent").getAsString()) {
            case "allow" -> Event.Result.ALLOW;
            case "deny" -> Event.Result.DENY;
            default -> Event.Result.DEFAULT;
        };
        event.setResult(result);
        JsonObject data = new JsonObject();
        data.addProperty("player", event.getEntity().getGameProfile().getName());
        data.addProperty("result", result.name());
        data.addProperty("hasPos", event.getSleepingLocation().isPresent());
        rec.event("SleepingTimeCheckEvent", data);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos head = CaseRecorder.pos(c.get("pos"));
        Direction facing = EntityCaseSupport.facing(c.get("facing").getAsString());
        BlockPos foot = head.relative(facing.getOpposite());
        for (Entity e : level.getEntities((Entity) null, new AABB(head).inflate(16.0), ent -> ent instanceof Monster)) {
            e.discard();
        }
        EntityCaseSupport.placeBed(level, head, facing);

        JsonObject profile = c.getAsJsonObject("player");
        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(
                UUID.fromString(profile.get("uuid").getAsString()), profile.get("name").getAsString()));
        RecordingPacketListener.attach(server, player, rec.ctx, false);
        player.setPos(head.getX() + 0.5, head.getY() + 0.5, head.getZ() + 0.5);
        player.gameMode.changeGameModeForPlayer(GameType.byName(c.get("gameType").getAsString()));
        level.setDayTime(c.get("dayTime").getAsLong());

        activePlayer = player;
        activeSpec = c;
        Either<Player.BedSleepingProblem, Unit>[] result = new Either[1];
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> result[0] = player.startSleepInBed(head)));
        out.addProperty("result", result[0] == null ? "null"
                : result[0].map(p -> "LEFT:" + p.name(), u -> "RIGHT:OK"));
        out.addProperty("sleeping", player.isSleeping());
        if (player.isSleeping()) {
            player.stopSleepInBed(true, false);
        }
        out.addProperty("sleepingAfterStop", player.isSleeping());
        activePlayer = null;
        activeSpec = null;
        rec.result("ServerPlayer.startSleepInBed", out);

        level.setBlock(head, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(foot, Blocks.AIR.defaultBlockState(), 3);
    }
}
