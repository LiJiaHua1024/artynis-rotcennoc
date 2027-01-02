package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.mojang.serialization.Codec;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraftforge.common.world.BiomeModifier;

import java.util.List;

/**
 * Q1176: {@code net/minecraft/world/level/biome/Biome#m_47536_} (getGenerationSettings).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/biome/Biome.java.patch#4.1}:
 * returning {@code this.modifiableBiomeInfo().get().generationSettings()} instead of the raw
 * original {@code generationSettings} field.
 */
public final class Q1176Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1176";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Biome plains = level.registryAccess().registryOrThrow(Registries.BIOME).get(Biomes.PLAINS);
        if (plains == null) {
            throw new IllegalStateException("Plains biome unavailable");
        }
        Holder<PlacedFeature> sampleFeature = null;
        for (HolderSet<PlacedFeature> step : plains.modifiableBiomeInfo().getOriginalBiomeInfo().generationSettings().features()) {
            if (step.size() > 0) {
                sampleFeature = step.get(0);
                break;
            }
        }
        if (sampleFeature == null) {
            throw new IllegalStateException("No sample PlacedFeature found in plains biome");
        }

        Biome custom = new Biome.BiomeBuilder()
                .hasPrecipitation(true)
                .temperature(0.8f)
                .downfall(0.4f)
                .specialEffects(plains.modifiableBiomeInfo().getOriginalBiomeInfo().effects())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY)
                .build();

        int origSteps = custom.getGenerationSettings().features().size();
        final Holder<PlacedFeature> featureToAdd = sampleFeature;
        BiomeModifier modifier = new BiomeModifier() {
            @Override
            public void modify(Holder<Biome> biomeHolder, Phase phase,
                               net.minecraftforge.common.world.ModifiableBiomeInfo.BiomeInfo.Builder builder) {
                if (phase == Phase.ADD) {
                    builder.getGenerationSettings().addFeature(GenerationStep.Decoration.UNDERGROUND_ORES, featureToAdd);
                }
            }

            @Override
            public Codec<? extends BiomeModifier> codec() {
                return null;
            }
        };
        custom.modifiableBiomeInfo().applyBiomeModifiers(Holder.direct(custom), List.of(modifier));

        int modifiedSteps = custom.getGenerationSettings().features().size();
        boolean sameAsOriginal = custom.getGenerationSettings()
                == custom.modifiableBiomeInfo().getOriginalBiomeInfo().generationSettings();

        JsonObject out = new JsonObject();
        out.addProperty("origSteps", origSteps);
        out.addProperty("modifiedSteps", modifiedSteps);
        out.addProperty("sameAsOriginal", sameAsOriginal);
        ctx.recordReturn("Biome.getGenerationSettings", out);
    }
}
