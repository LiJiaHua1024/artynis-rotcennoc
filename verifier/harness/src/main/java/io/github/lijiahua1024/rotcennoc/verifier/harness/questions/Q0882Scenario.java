package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.common.ForgeConfig;

/**
 * Q0882: {@code net/minecraft/world/entity/monster/Zombie#m_7572_} (randomizeReinforcementsChance).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Zombie.java.patch#8.1}:
 * multiplying {@code random.nextDouble()} by {@code ForgeConfig.SERVER.zombieBaseSummonChance.get()}.
 */
public final class Q0882Scenario implements QuestionScenario {
    private static final class ExposedZombie extends Zombie {
        ExposedZombie(ServerLevel level) {
            super(EntityType.ZOMBIE, level);
        }

        void callRandomizeReinforcementsChance() {
            super.randomizeReinforcementsChance();
        }
    }

    @Override
    public String questionId() {
        return "Q0882";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        double original = ForgeConfig.SERVER.zombieBaseSummonChance.get();
        ExposedZombie zombie = new ExposedZombie(level);
        AttributeInstance attr = zombie.getAttribute(Attributes.SPAWN_REINFORCEMENTS_CHANCE);
        try {
            // Setting config to 0.0 makes Forge deterministically produce 0.0 regardless of random roll,
            // while vanilla multiplies by 0.1F.
            ForgeConfig.SERVER.zombieBaseSummonChance.set(0.0D);
            attr.setBaseValue(0.75D);
            zombie.callRandomizeReinforcementsChance();
            double valueWithZero = attr.getBaseValue();

            JsonObject out = new JsonObject();
            out.addProperty("case", "config_zero");
            out.addProperty("isExactlyZero", valueWithZero == 0.0D);
            out.addProperty("value", NbtJson.d(valueWithZero));
            ctx.recordReturn("Zombie.randomizeReinforcementsChance", out);
        } finally {
            ForgeConfig.SERVER.zombieBaseSummonChance.set(original);
            zombie.discard();
        }
    }
}
