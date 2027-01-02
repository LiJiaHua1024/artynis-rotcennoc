package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraftforge.entity.PartEntity;

/**
 * Q0549: {@code net/minecraft/server/level/ChunkMap#addEntity(Entity)}.
 *
 * <p>Covers {@code ChunkMap.java.patch#6.1}: skipping any {@link PartEntity} instead of only
 * {@code EnderDragonPart}.
 */
public final class Q0549Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0549";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie parent = EntityType.ZOMBIE.create(level);
        if (parent == null) {
            throw new IllegalStateException("Failed to create parent zombie for Q0549");
        }
        double x = QuestionArena.ORIGIN.getX() + 0.5;
        double y = QuestionArena.ORIGIN.getY();
        double z = QuestionArena.ORIGIN.getZ() + 0.5;
        parent.setPos(x, y, z);

        final int[] packetCalls = new int[]{0};
        PartEntity<Zombie> part = new PartEntity<>(parent) {
            @Override
            protected void defineSynchedData() {
            }

            @Override
            protected void readAdditionalSaveData(CompoundTag tag) {
            }

            @Override
            protected void addAdditionalSaveData(CompoundTag tag) {
            }

            @Override
            public Packet<ClientGamePacketListener> getAddEntityPacket() {
                packetCalls[0]++;
                throw new UnsupportedOperationException("PartEntity has no add-entity packet");
            }
        };
        part.setPos(x, y, z);

        ServerPlayer viewer = QuestionArena.createFakePlayer(
                server, level, "Q0549Viewer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        boolean addedPart = false;
        boolean addedParent = false;
        boolean partPacketThrew = false;
        try {
            level.addNewPlayer(viewer);
            // Forge skips PartEntity in ChunkMap#addEntity; reverting #6.1 tracks it and invokes getAddEntityPacket().
            addedParent = level.addFreshEntity(parent);
            try {
                addedPart = level.addFreshEntity(part);
            } catch (UnsupportedOperationException expected) {
                partPacketThrew = true;
            }
        } finally {
            level.removePlayerImmediately(viewer, Entity.RemovalReason.DISCARDED);
            part.discard();
            parent.discard();
        }

        JsonObject out = new JsonObject();
        out.addProperty("addedParent", addedParent);
        out.addProperty("addedPart", addedPart);
        out.addProperty("packetCalls", packetCalls[0]);
        out.addProperty("partPacketThrew", partPacketThrew);
        ctx.recordReturn("ChunkMap.addEntity", out);
    }
}
