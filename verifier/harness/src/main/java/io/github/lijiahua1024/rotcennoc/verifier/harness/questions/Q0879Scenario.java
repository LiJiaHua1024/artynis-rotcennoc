package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.common.ForgeConfig;

/**
 * Q0879: {@code net/minecraft/world/entity/monster/Zombie#getSpawnAsBabyOdds(RandomSource)}.
 *
 * <p>Covers {@code Zombie.java.patch#7.1}: reading {@code ForgeConfig.SERVER.zombieBabyChance.get()}
 * instead of hardcoding {@code 0.05F}.
 */
public final class Q0879Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0879";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        double orig = ForgeConfig.SERVER.zombieBabyChance.get();
        try {
            ForgeConfig.SERVER.zombieBabyChance.set(1.0D);
            boolean alwaysBaby = Zombie.getSpawnAsBabyOdds(RandomSource.create(123L));

            ForgeConfig.SERVER.zombieBabyChance.set(0.0D);
            boolean neverBaby = Zombie.getSpawnAsBabyOdds(RandomSource.create(123L));

            ForgeConfig.SERVER.zombieBabyChance.set(0.5D);
            int halfCount = 0;
            RandomSource halfRng = RandomSource.create(42L);
            for (int i = 0; i < 20; i++) {
                if (Zombie.getSpawnAsBabyOdds(halfRng)) {
                    halfCount++;
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("alwaysBaby", alwaysBaby);
            out.addProperty("neverBaby", neverBaby);
            out.addProperty("halfCount", halfCount);
            ctx.recordReturn("Zombie.getSpawnAsBabyOdds", out);
        } finally {
            ForgeConfig.SERVER.zombieBabyChance.set(orig);
        }
    }
}
