package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraftforge.common.world.BiomeModifier;
import net.minecraftforge.common.world.ModifiableBiomeInfo;

import java.util.List;

/**
 * Q1175: {@code net/minecraft/world/level/biome/Biome#m_47518_} (getMobSettings).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/biome/Biome.java.patch#3.1}:
 * returning {@code this.modifiableBiomeInfo().get().mobSpawnSettings()} instead of the raw field.
 */
public final class Q1175Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1175";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Biome biome = new Biome.BiomeBuilder()
                .hasPrecipitation(false)
                .temperature(0.5f)
                .downfall(0.5f)
                .specialEffects(new BiomeSpecialEffects.Builder()
                        .fogColor(0xC0D8FF)
                        .waterColor(0x3F76E4)
                        .waterFogColor(0x050533)
                        .skyColor(0x78A7FF)
                        .build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY)
                .build();

        int beforeCount = biome.getMobSettings().getMobs(MobCategory.CREATURE).unwrap().size();

        BiomeModifier addCat = new BiomeModifier() {
            @Override
            public void modify(Holder<Biome> holder, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
                if (phase == Phase.ADD) {
                    builder.getMobSpawnSettings().addSpawn(
                            MobCategory.CREATURE, new MobSpawnSettings.SpawnerData(EntityType.CAT, 10, 1, 1));
                }
            }

            @Override
            public Codec<? extends BiomeModifier> codec() {
                return null;
            }
        };
        biome.modifiableBiomeInfo().applyBiomeModifiers(Holder.direct(biome), List.of(addCat));

        List<MobSpawnSettings.SpawnerData> afterSpawns = biome.getMobSettings().getMobs(MobCategory.CREATURE).unwrap();
        boolean hasCat = false;
        for (MobSpawnSettings.SpawnerData data : afterSpawns) {
            if (data.type == EntityType.CAT) {
                hasCat = true;
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("beforeCount", beforeCount);
        out.addProperty("afterCount", afterSpawns.size());
        out.addProperty("hasCatAfterModifier", hasCat);
        ctx.recordReturn("Biome.getMobSettings", out);
    }
}
