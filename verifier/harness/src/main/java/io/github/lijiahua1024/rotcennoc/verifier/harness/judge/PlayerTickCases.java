package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.SleepingTimeCheckEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;
import java.util.function.Consumer;

/** Player#tick (m_8119_): pre/post tick events and sleeping time check while sleeping in a random bed. */
final class PlayerTickCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    private Player activePlayer;
    private JsonObject activeSpec;
    private boolean watchingPlayerTick;
    private boolean watchingSleepTime;
    private long savedDayTime;

    private final Consumer<TickEvent.PlayerTickEvent> onTick = event -> playerTick(event);
    private final Consumer<SleepingTimeCheckEvent> onSleepTime = event -> sleepTime(event);

    PlayerTickCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        savedDayTime = level.getDayTime();
        MinecraftForge.EVENT_BUS.addListener(onTick);
        MinecraftForge.EVENT_BUS.addListener(onSleepTime);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onTick);
        MinecraftForge.EVENT_BUS.unregister(onSleepTime);
        activePlayer = null;
        activeSpec = null;
        watchingPlayerTick = false;
        watchingSleepTime = false;
        level.setDayTime(savedDayTime);
    }

    private void playerTick(TickEvent.PlayerTickEvent event) {
        if (!watchingPlayerTick || activePlayer == null || event.player != activePlayer) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("phase", event.phase.name());
        data.addProperty("sleeping", event.player.isSleeping());
        rec.event("TickEvent.PlayerTickEvent", data);
    }

    private void sleepTime(SleepingTimeCheckEvent event) {
        if (!watchingSleepTime || activePlayer == null || event.getEntity() != activePlayer) {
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
        EntityCaseSupport.placeBed(level, head, facing);

        JsonObject profile = c.getAsJsonObject("player");
        Player player = new Player(level, head, 0.0F, new GameProfile(
                UUID.fromString(profile.get("uuid").getAsString()), profile.get("name").getAsString())) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
        player.setNoGravity(true);
        player.setPos(head.getX() + 0.5, head.getY() + 0.5, head.getZ() + 0.5);
        if (c.get("sleeping").getAsBoolean()) {
            player.startSleeping(head);
        }
        level.setDayTime(c.get("dayTime").getAsLong());

        activeSpec = c;
        activePlayer = player;
        watchingSleepTime = true;
        watchingPlayerTick = true;
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(player::tick));
        watchingSleepTime = false;
        watchingPlayerTick = false;
        out.addProperty("sleepingAfter", player.isSleeping());
        out.addProperty("pose", player.getPose().name());
        if (player.isSleeping()) {
            player.stopSleeping();
        }
        activePlayer = null;
        activeSpec = null;
        rec.result("Player.tick", out);

        level.setBlock(head, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(foot, Blocks.AIR.defaultBlockState(), 3);
    }
}
