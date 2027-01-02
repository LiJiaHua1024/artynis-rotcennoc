package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0514: {@code net/minecraft/server/Bootstrap#m_135889_} (validate).
 *
 * <p>Covers {@code patches/net/minecraft/server/Bootstrap.java.patch#2.1}:
 * removes the {@code DefaultAttributes.validate()} call so entities lacking default attributes at
 * bootstrap time do not emit a validation error log.
 */
public final class Q0514Scenario implements QuestionScenario {
    private static final ResourceLocation NO_ATTR_ENTITY_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0514_no_attr_entity");

    @Override
    public String questionId() {
        return "Q0514";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ensureDummyEntityRegistered();
        // Under Forge, DefaultAttributes.validate() is removed so no error log is emitted.
        // Under reverted vanilla, TraceLogAppender records the missing-attributes ERROR log.
        Bootstrap.validate();

        JsonObject out = new JsonObject();
        out.addProperty("validated", true);
        out.addProperty("entityId", NO_ATTR_ENTITY_ID.toString());
        ctx.recordReturn("Bootstrap.validate", out);
    }

    @SuppressWarnings("unchecked")
    private static void ensureDummyEntityRegistered() {
        if (ForgeRegistries.ENTITY_TYPES.containsKey(NO_ATTR_ENTITY_ID)) {
            return;
        }
        ForgeRegistry<EntityType<?>> entityReg = (ForgeRegistry<EntityType<?>>) ForgeRegistries.ENTITY_TYPES;
        MappedRegistry<?> builtinEntities = (MappedRegistry<?>) (Object) BuiltInRegistries.ENTITY_TYPE;
        builtinEntities.unfreeze();
        entityReg.unfreeze();
        try {
            EntityType<Pig> dummy = EntityType.Builder.<Pig>of(Pig::new, MobCategory.CREATURE)
                    .sized(0.9F, 0.9F)
                    .build(NO_ATTR_ENTITY_ID.toString());
            entityReg.register(NO_ATTR_ENTITY_ID, dummy);
        } finally {
            entityReg.freeze();
            builtinEntities.freeze();
        }
    }
}
