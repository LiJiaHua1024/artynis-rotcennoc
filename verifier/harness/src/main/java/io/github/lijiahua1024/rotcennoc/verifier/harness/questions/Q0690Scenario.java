package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Q0690: {@code net/minecraft/world/entity/Entity#m_5552_} (spawnAtLocation).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#21.1}:
 * {@code if (captureDrops() != null) captureDrops().add(itemEntity); else level.addFreshEntity(itemEntity);}.
 */
public final class Q0690Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0690";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        try {
            // Case 1 (taken branch): captureDrops != null collects item instead of spawning it into level.
            Collection<ItemEntity> captured = new ArrayList<>();
            pig.captureDrops(captured);
            ItemEntity ret1 = pig.spawnAtLocation(new ItemStack(Items.APPLE), 0.5f);
            List<ItemEntity> worldItems1 = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX);
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "captured");
            out1.addProperty("returnedNonNull", ret1 != null);
            out1.addProperty("capturedCount", captured.size());
            out1.addProperty("worldCount", worldItems1.size());
            ctx.recordReturn("Entity.spawnAtLocation", out1);
            for (ItemEntity ie : worldItems1) {
                ie.discard();
            }

            // Case 2 (notTaken branch): captureDrops == null spawns item directly into level.
            pig.captureDrops(null);
            ItemEntity ret2 = pig.spawnAtLocation(new ItemStack(Items.BREAD), 0.5f);
            List<ItemEntity> worldItems2 = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX);
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "uncaptured");
            out2.addProperty("returnedNonNull", ret2 != null);
            out2.addProperty("worldCount", worldItems2.size());
            ctx.recordReturn("Entity.spawnAtLocation", out2);
            for (ItemEntity ie : worldItems2) {
                ie.discard();
            }

            // Case 3: empty stack returns null.
            ItemEntity ret3 = pig.spawnAtLocation(ItemStack.EMPTY, 0.5f);
            JsonObject out3 = new JsonObject();
            out3.addProperty("case", "empty_stack");
            out3.addProperty("returnedNull", ret3 == null);
            ctx.recordReturn("Entity.spawnAtLocation", out3);
        } finally {
            pig.captureDrops(null);
            pig.discard();
            for (ItemEntity ie : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                ie.discard();
            }
            QuestionArena.clearArena(level);
        }
    }
}
