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
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.PlayLevelSoundEvent;

import java.util.UUID;
import java.util.function.Consumer;

/** BucketItem#playEmptySound (m_7718_) on the custom Forge fluid bucket with random position and player. */
final class BucketSoundCases implements RandomCases.CaseExecutor {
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
        out.addProperty("outcome", CaseRecorder.outcome(
                () -> TestMod.TEST_CUSTOM_BUCKET.get().triggerPlayEmptySound(actor, level, pos)));
        watching = false;
        activePos = null;
        out.addProperty("fluid", BuiltInRegistries.FLUID.getKey(TestMod.TEST_CUSTOM_BUCKET.get().getFluid()).toString());
        rec.result("BucketItem.playEmptySound", out);
    }
}
