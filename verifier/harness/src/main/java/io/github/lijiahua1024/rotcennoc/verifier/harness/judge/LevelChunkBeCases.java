package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;

/** LevelChunk#getBlockEntity (m_5685_) over random creation types and removed block entities. */
final class LevelChunkBeCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LevelChunkBeCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        boolean entityBlock = c.get("entityBlock").getAsBoolean();
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos, entityBlock ? TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState()
                : Blocks.STONE.defaultBlockState(), 3);
        LevelChunk chunk = level.getChunkAt(pos);
        List<BlockEntity> seen = new ArrayList<>();
        int step = 0;
        for (JsonElement element : c.getAsJsonArray("steps")) {
            String op = element.getAsString();
            JsonObject data = new JsonObject();
            data.addProperty("step", step++);
            data.addProperty("op", op);
            switch (op) {
                case "imm" -> data.addProperty("outcome", CaseRecorder.outcome(
                        () -> data.addProperty("result", describe(
                                chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE), seen))));
                case "check" -> data.addProperty("outcome", CaseRecorder.outcome(
                        () -> data.addProperty("result", describe(
                                chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK), seen))));
                case "queued" -> data.addProperty("outcome", CaseRecorder.outcome(
                        () -> data.addProperty("result", describe(
                                chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.QUEUED), seen))));
                case "removed" -> {
                    BlockEntity be = chunk.getBlockEntities().get(pos);
                    if (be != null) {
                        be.setRemoved();
                    }
                    data.addProperty("had", be != null);
                    data.addProperty("removedFlag", be != null && be.isRemoved());
                }
                default -> throw new IllegalArgumentException("Unknown step " + op);
            }
            data.addProperty("mapHas", chunk.getBlockEntities().containsKey(pos));
            rec.result("LevelChunk.getBlockEntityStep", data);
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), 3);
    }

    private static String describe(BlockEntity be, List<BlockEntity> seen) {
        if (be == null) {
            return "null";
        }
        int index = -1;
        for (int i = 0; i < seen.size(); i++) {
            if (seen.get(i) == be) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            seen.add(be);
            index = seen.size() - 1;
        }
        return "be" + index + "|removed=" + be.isRemoved();
    }
}
