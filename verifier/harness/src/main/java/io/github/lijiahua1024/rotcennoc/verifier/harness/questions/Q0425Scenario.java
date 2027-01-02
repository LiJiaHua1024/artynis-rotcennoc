package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.data.loot.EntityLootSubProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.flag.FeatureFlags;

import java.util.stream.Stream;

/**
 * Q0425: {@code net/minecraft/data/loot/EntityLootSubProvider#m_245552_} (canHaveLootTable).
 *
 * <p>Covers {@code patches/net/minecraft/data/loot/EntityLootSubProvider.java.patch#3.1}:
 * making {@code canHaveLootTable} an instance method instead of {@code static}.
 */
public final class Q0425Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0425";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestProvider provider = new TestProvider();
        JsonObject out = new JsonObject();
        out.addProperty("pig", provider.check(EntityType.PIG));
        out.addProperty("armorStand", provider.check(EntityType.ARMOR_STAND));
        out.addProperty("arrow", provider.check(EntityType.ARROW));

        final boolean[] generatedAny = new boolean[]{false};
        provider.generate((id, builder) -> generatedAny[0] = true);
        out.addProperty("generatedAny", generatedAny[0]);
        ctx.recordReturn("EntityLootSubProvider.canHaveLootTable", out);
    }

    private static final class TestProvider extends EntityLootSubProvider {
        TestProvider() {
            super(FeatureFlags.REGISTRY.allFlags());
        }

        @Override
        public void generate() {
        }

        @Override
        protected Stream<EntityType<?>> getKnownEntityTypes() {
            return Stream.of(EntityType.PIG);
        }

        @Override
        protected boolean canHaveLootTable(EntityType<?> type) {
            return false;
        }

        boolean check(EntityType<?> type) {
            return super.canHaveLootTable(type);
        }
    }
}
