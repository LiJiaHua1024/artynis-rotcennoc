package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.level.ChunkDataEvent;

import java.util.function.Consumer;

/**
 * Q1340: {@code net/minecraft/world/level/chunk/storage/ChunkSerializer#m_188230_} (read).
 *
 * <p>Covers all 3 changes in {@code patches/net/minecraft/world/level/chunk/storage/ChunkSerializer.java.patch}:
 * <ul>
 *   <li>#1.1: {@code if (tag.contains("ForgeCaps")) ((LevelChunk) chunk).readCapsFromNBT(...)}</li>
 *   <li>#2.1: {@code ChunkDataEvent.Load} for {@code ChunkStatus.ChunkType.LEVELCHUNK}</li>
 *   <li>#3.1: {@code ChunkDataEvent.Load} for {@code ChunkStatus.ChunkType.PROTOCHUNK}</li>
 * </ul>
 */
public final class Q1340Scenario implements QuestionScenario {
    private static final ResourceLocation CAP_KEY = new ResourceLocation(TestMod.MOD_ID, "q1340_chunk_cap");

    @Override
    public String questionId() {
        return "Q1340";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkPos chunkPos = new ChunkPos(QuestionArena.ORIGIN);
        LevelChunk loadedChunk = level.getChunk(chunkPos.x, chunkPos.z);
        CompoundTag baseTag = ChunkSerializer.write(level, loadedChunk);

        final String[] currentCase = new String[]{""};
        final Consumer<AttachCapabilitiesEvent<LevelChunk>> attachListener = event -> {
            event.addCapability(CAP_KEY, new ICapabilitySerializable<CompoundTag>() {
                @Override
                public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                    return LazyOptional.empty();
                }

                @Override
                public CompoundTag serializeNBT() {
                    return new CompoundTag();
                }

                @Override
                public void deserializeNBT(CompoundTag nbt) {
                    TestHooks.emit("Q1340.readCaps", "marker", nbt.getInt("marker"));
                }
            });
        };

        MinecraftForge.EVENT_BUS.addGenericListener(LevelChunk.class, attachListener);
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0]);
             QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkDataEvent.Load event) -> {
                if (!chunkPos.equals(event.getChunk().getPos())) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("statusType", event.getStatus().name());
                ev.addProperty("hasForgeCaps", event.getData().contains("ForgeCaps"));
                ctx.recordEvent("ChunkDataEvent.Load", ev);
            });

            // Case 1 (#1.1 + #2.1): LEVELCHUNK with ForgeCaps.
            currentCase[0] = "levelchunk_with_caps";
            CompoundTag fullWithCaps = baseTag.copy();
            CompoundTag forgeCaps = new CompoundTag();
            CompoundTag capData = new CompoundTag();
            capData.putInt("marker", 77);
            forgeCaps.put(CAP_KEY.toString(), capData);
            fullWithCaps.put("ForgeCaps", forgeCaps);
            ProtoChunk res1 = ChunkSerializer.read(level, level.getPoiManager(), chunkPos, fullWithCaps);
            record(ctx, currentCase[0], res1 != null);

            // Case 2 (#2.1 without ForgeCaps): exercises !tag.contains("ForgeCaps") branch.
            currentCase[0] = "levelchunk_no_caps";
            CompoundTag fullNoCaps = baseTag.copy();
            fullNoCaps.remove("ForgeCaps");
            ProtoChunk res2 = ChunkSerializer.read(level, level.getPoiManager(), chunkPos, fullNoCaps);
            record(ctx, currentCase[0], res2 != null);

            // Case 3 (#3.1): PROTOCHUNK load.
            currentCase[0] = "protochunk";
            CompoundTag protoTag = baseTag.copy();
            protoTag.putString("Status", "minecraft:empty");
            protoTag.remove("ForgeCaps");
            ProtoChunk res3 = ChunkSerializer.read(level, level.getPoiManager(), chunkPos, protoTag);
            record(ctx, currentCase[0], res3 != null);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(attachListener);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean nonNull) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("nonNull", nonNull);
        ctx.recordReturn("ChunkSerializer.read", out);
    }
}
