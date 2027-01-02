package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;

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

    @Override
    public String questionId() {
        return "Q1341";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] mode = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AttachCapabilitiesEvent<LevelChunk> event) -> {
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
            });

            // Case 1: LevelChunk with serializable capability -> ForgeCaps written.
            mode[0] = 1;
            LevelChunk withCap = new LevelChunk(level, CHUNK_WITH_CAP);
            CompoundTag tagWithCap = ChunkSerializer.write(level, withCap);
            JsonObject outWithCap = new JsonObject();
            outWithCap.addProperty("case", "with_cap");
            outWithCap.addProperty("hasForgeCaps", tagWithCap.contains("ForgeCaps"));
            outWithCap.addProperty("marker", tagWithCap.getCompound("ForgeCaps").getCompound(CAP_ID.toString()).getString("marker"));
            ctx.recordReturn("ChunkSerializer.write", outWithCap);

            // Case 2: LevelChunk without capability -> ForgeCaps omitted.
            mode[0] = 0;
            LevelChunk withoutCap = new LevelChunk(level, CHUNK_WITHOUT_CAP);
            CompoundTag tagWithoutCap = ChunkSerializer.write(level, withoutCap);
            JsonObject outWithoutCap = new JsonObject();
            outWithoutCap.addProperty("case", "without_cap");
            outWithoutCap.addProperty("hasForgeCaps", tagWithoutCap.contains("ForgeCaps"));
            ctx.recordReturn("ChunkSerializer.write", outWithoutCap);

            // Case 3: throwing capability -> exception caught and logged.
            mode[0] = 2;
            LevelChunk throwingChunk = new LevelChunk(level, CHUNK_THROWING);
            CompoundTag tagThrowing = ChunkSerializer.write(level, throwingChunk);
            JsonObject outThrowing = new JsonObject();
            outThrowing.addProperty("case", "throwing_cap");
            outThrowing.addProperty("hasForgeCaps", tagThrowing.contains("ForgeCaps"));
            ctx.recordReturn("ChunkSerializer.write", outThrowing);
        }
    }
}
