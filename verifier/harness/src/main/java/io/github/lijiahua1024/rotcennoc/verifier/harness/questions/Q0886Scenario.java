package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zoglin;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.UUID;

/**
 * Q0886: {@code net/minecraft/world/entity/monster/hoglin/Hoglin#m_34531_} (finishConversion).
 *
 * <p>Covers {@code Hoglin.java.patch#2.1}: posting {@link LivingConversionEvent.Post} via
 * {@code ForgeEventFactory.onLivingConvert(this, zoglin)}.
 */
public final class Q0886Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID HOGLIN_UUID = UUID.fromString("00000000-0000-4000-8000-000000000886");

    @Override
    public String questionId() {
        return "Q0886";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ProbeHoglin hoglin = new ProbeHoglin(level);
        hoglin.setUUID(HOGLIN_UUID);
        hoglin.setNoAi(true);
        hoglin.setNoGravity(true);
        hoglin.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        hoglin.setImmuneToZombification(false);
        CompoundTag nbt = new CompoundTag();
        hoglin.addAdditionalSaveData(nbt);
        nbt.putInt("TimeInOverworld", 300);
        hoglin.readAdditionalSaveData(nbt);
        level.addFreshEntity(hoglin);

        final int[] postEvents = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != hoglin) {
                    return;
                }
                postEvents[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("sourceType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
                ev.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            hoglin.triggerConversionStep();

            int zoglinCount = level.getEntitiesOfClass(Zoglin.class, new AABB(BASE).inflate(8.0)).size();
            JsonObject out = new JsonObject();
            out.addProperty("hoglinRemoved", hoglin.isRemoved());
            out.addProperty("zoglinCount", zoglinCount);
            out.addProperty("postEventCount", postEvents[0]);
            ctx.recordReturn("Hoglin.finishConversion", out);
        } finally {
            for (Zoglin z : level.getEntitiesOfClass(Zoglin.class, new AABB(BASE).inflate(8.0))) {
                z.discard();
            }
            hoglin.discard();
        }
    }

    private static final class ProbeHoglin extends Hoglin {
        ProbeHoglin(Level level) {
            super(EntityType.HOGLIN, level);
        }

        void triggerConversionStep() {
            this.customServerAiStep();
        }
    }
}
