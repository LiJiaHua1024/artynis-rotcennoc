package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.PlayLevelSoundEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;

/** BucketItem#playEmptySound (m_7718_) across custom and vanilla buckets with random position and player. */
final class BucketSoundCases implements RandomCases.CaseExecutor {
    private static final Method PLAY_EMPTY_SOUND = findPlayEmptySound();

    private final MinecraftServer server;
    private final ServerLevel level;
    private final CaseRecorder rec;

    private BlockPos activePos;
    private boolean watching;

    private final Consumer<PlayLevelSoundEvent.AtPosition> onSound = event -> sound(event);

    BucketSoundCases(MinecraftServer server, ServerLevel level, CaseRecorder rec) {
        this.server = server;
        this.level = level;
        this.rec = rec;
    }

    private static Method findPlayEmptySound() {
        for (Method m : BucketItem.class.getDeclaredMethods()) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 3
                    && params[0] == Player.class
                    && params[1] == LevelAccessor.class
                    && params[2] == BlockPos.class
                    && m.getReturnType() == void.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("Could not locate BucketItem#playEmptySound(Player, LevelAccessor, BlockPos)");
    }

    private static void invokePlayEmptySound(BucketItem bucket, ServerPlayer player, LevelAccessor level, BlockPos pos) {
        try {
            PLAY_EMPTY_SOUND.invoke(bucket, player, level, pos);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("BucketItem#playEmptySound failed", cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("BucketItem#playEmptySound inaccessible", e);
        }
    }

    @Override
    public void open() {
        MinecraftForge.EVENT_BUS.addListener(onSound);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onSound);
        watching = false;
        activePos = null;
    }

    private void sound(PlayLevelSoundEvent.AtPosition event) {
        if (!watching || activePos == null || event.getLevel() != level) {
            return;
        }
        if (event.getPosition().distanceToSqr(Vec3.atCenterOf(activePos)) > 2.0D) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("sound", event.getSound() == null ? "null"
                : event.getSound().value().getLocation().toString());
        data.addProperty("source", event.getSource().getName());
        rec.event("PlayLevelSoundEvent.AtPosition", data);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        String kind = c.has("kind") ? c.get("kind").getAsString() : "custom";
        BucketItem bucket = switch (kind) {
            case "custom" -> TestMod.TEST_CUSTOM_BUCKET.get();
            case "water" -> (BucketItem) Items.WATER_BUCKET;
            case "lava" -> (BucketItem) Items.LAVA_BUCKET;
            case "empty" -> (BucketItem) Items.BUCKET;
            case "t27_lava_no_sound" -> TestMod.TEST_T27_LAVA_BUCKET.get();
            default -> throw new IllegalArgumentException("Unknown bucket kind: " + kind);
        };
        ServerPlayer player = null;
        if (!c.get("player").isJsonNull()) {
            JsonObject profile = c.getAsJsonObject("player");
            player = new ServerPlayer(server, level, new GameProfile(
                    UUID.fromString(profile.get("uuid").getAsString()), profile.get("name").getAsString()));
            RecordingPacketListener.attach(server, player, rec.ctx, false);
            player.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        }
        activePos = pos;
        watching = true;
        JsonObject out = new JsonObject();
        ServerPlayer actor = player;
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            if ("custom".equals(kind)) {
                TestMod.TEST_CUSTOM_BUCKET.get().triggerPlayEmptySound(actor, level, pos);
            } else {
                invokePlayEmptySound(bucket, actor, level, pos);
            }
        }));
        watching = false;
        activePos = null;
        out.addProperty("kind", kind);
        out.addProperty("fluid", BuiltInRegistries.FLUID.getKey(bucket.getFluid()).toString());
        rec.result("BucketItem.playEmptySound", out);
    }
}
