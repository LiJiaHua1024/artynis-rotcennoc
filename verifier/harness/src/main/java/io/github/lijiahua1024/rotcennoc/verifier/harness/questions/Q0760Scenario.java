package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.common.util.BrainBuilder;
import net.minecraftforge.event.entity.living.LivingMakeBrainEvent;

/**
 * Q0760: {@code net/minecraft/world/entity/LivingEntity#m_7378_} (readAdditionalSaveData).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#8.1}:
 * calling {@code ForgeHooks.onLivingMakeBrain(this, makeBrain(dyn), dyn)} when reading a
 * compound {@code "Brain"} tag from entity NBT.
 */
public final class Q0760Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0760";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Villager villager = EntityType.VILLAGER.create(level);
        if (villager == null) {
            throw new IllegalStateException("Failed to create Villager");
        }
        final String[] currentCase = new String[]{""};
        final boolean[] mutateBrain = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingMakeBrainEvent event) -> {
                if (event.getEntity() != villager) {
                    return;
                }
                BrainBuilder<Villager> builder = event.getTypedBrainBuilder(villager);
                int memoryCountBefore = builder.getMemoryTypes().size();
                int sensorCountBefore = builder.getSensorTypes().size();
                if (mutateBrain[0]) {
                    builder.getMemoryTypes().add(MemoryModuleType.ANGRY_AT);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("memoryCountBefore", memoryCountBefore);
                data.addProperty("sensorCountBefore", sensorCountBefore);
                data.addProperty("mutated", mutateBrain[0]);
                ctx.recordEvent("LivingMakeBrainEvent", data);
            });

            // Case 1: NBT without Brain tag (branch false).
            currentCase[0] = "missing_brain_tag";
            mutateBrain[0] = false;
            villager.readAdditionalSaveData(new CompoundTag());
            recordBrain(ctx, currentCase[0], villager);

            // Case 2: NBT with non-compound Brain tag (tag type != 10, branch false).
            currentCase[0] = "wrong_type_brain_tag";
            mutateBrain[0] = false;
            CompoundTag wrongType = new CompoundTag();
            wrongType.putString("Brain", "not_a_compound");
            villager.readAdditionalSaveData(wrongType);
            recordBrain(ctx, currentCase[0], villager);

            // Case 3: NBT with compound Brain tag; event mutates builder and replaces entity brain.
            currentCase[0] = "compound_brain_tag";
            mutateBrain[0] = true;
            CompoundTag withBrain = new CompoundTag();
            CompoundTag brainTag = new CompoundTag();
            brainTag.put("memories", new CompoundTag());
            withBrain.put("Brain", brainTag);
            villager.readAdditionalSaveData(withBrain);
            recordBrain(ctx, currentCase[0], villager);
        } finally {
            villager.discard();
        }
    }

    private static void recordBrain(ScenarioContext ctx, String caseName, Villager villager) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("angryAtRegistered",
                villager.getBrain().checkMemory(MemoryModuleType.ANGRY_AT, MemoryStatus.VALUE_ABSENT));
        ctx.recordReturn("LivingEntity.readAdditionalSaveData", out);
    }
}
