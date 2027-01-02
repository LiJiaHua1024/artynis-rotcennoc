package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;

import java.util.function.Consumer;

/**
 * Q1341: {@code net/minecraft/world/level/chunk/storage/ChunkSerializer#m_63454_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/chunk/storage/ChunkSerializer.java.patch#4.1}:
 * serializing {@code LevelChunk#writeCapsToNBT()} under {@code "ForgeCaps"} and catching exceptions.
 */
public final class Q1341Scenario implements QuestionScenario {
    private static final ResourceLocation CAP_ID = new ResourceLocation(TestMod.MOD_ID, "q1341_chunk_cap");
    private static final ChunkPos CHUNK_WITH_CAP = new ChunkPos(7000, 7000);
    private static final ChunkPos CHUNK_WITHOUT_CAP = new ChunkPos(7001, 7001);
    private static final ChunkPos CHUNK_THROWING = new ChunkPos(7002, 7002);
    private static final ChunkPos CHUNK_PROTO = new ChunkPos(7003, 7003);

    @Override
    public String questionId() {
        return "Q1341";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] mode = new int[]{0};
        Consumer<AttachCapabilitiesEvent<LevelChunk>> listener = event -> {
            if (mode[0] == 1 || mode[0] == 2) {
                final boolean doThrow = (mode[0] == 2);
                event.addCapability(CAP_ID, new ICapabilitySerializable<CompoundTag>() {
                    @Override
                    public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                        return LazyOptional.empty();
                    }

                    @Override
                    public CompoundTag serializeNBT() {
                        if (doThrow) {
                            throw new IllegalStateException("q1341 intentional cap serialize failure");
                        }
                        CompoundTag tag = new CompoundTag();
                        tag.putString("marker", "q1341_ok");
                        return tag;
                    }

                    @Override
                    public void deserializeNBT(CompoundTag nbt) {
                    }
                });
            }
        };
        MinecraftForge.EVENT_BUS.addGenericListener(LevelChunk.class, listener);
        try {
            mode[0] = 1;
            LevelChunk withCap = new LevelChunk(level, CHUNK_WITH_CAP);
            CompoundTag tagWithCap = ChunkSerializer.write(level, withCap);
            JsonObject outWithCap = new JsonObject();
            outWithCap.addProperty("case", "with_cap");
            outWithCap.addProperty("hasForgeCaps", tagWithCap.contains("ForgeCaps"));
            outWithCap.addProperty("marker", tagWithCap.getCompound("ForgeCaps").getCompound(CAP_ID.toString()).getString("marker"));
            ctx.recordReturn("ChunkSerializer.write", outWithCap);

            mode[0] = 0;
            LevelChunk withoutCap = new LevelChunk(level, CHUNK_WITHOUT_CAP);
            CompoundTag tagWithoutCap = ChunkSerializer.write(level, withoutCap);
            JsonObject outWithoutCap = new JsonObject();
            outWithoutCap.addProperty("case", "without_cap");
            outWithoutCap.addProperty("hasForgeCaps", tagWithoutCap.contains("ForgeCaps"));
            ctx.recordReturn("ChunkSerializer.write", outWithoutCap);

            mode[0] = 2;
            LevelChunk throwingChunk = new LevelChunk(level, CHUNK_THROWING);
            CompoundTag tagThrowing = ChunkSerializer.write(level, throwingChunk);
            JsonObject outThrowing = new JsonObject();
            outThrowing.addProperty("case", "throwing_cap");
            outThrowing.addProperty("hasForgeCaps", tagThrowing.contains("ForgeCaps"));
            ctx.recordReturn("ChunkSerializer.write", outThrowing);

            mode[0] = 0;
            ProtoChunk protoChunk = new ProtoChunk(
                    CHUNK_PROTO, UpgradeData.EMPTY, level,
                    level.registryAccess().registryOrThrow(Registries.BIOME), null);
            CompoundTag tagProto = ChunkSerializer.write(level, protoChunk);
            JsonObject outProto = new JsonObject();
            outProto.addProperty("case", "proto_chunk");
            outProto.addProperty("hasForgeCaps", tagProto.contains("ForgeCaps"));
            ctx.recordReturn("ChunkSerializer.write", outProto);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
    }
}
