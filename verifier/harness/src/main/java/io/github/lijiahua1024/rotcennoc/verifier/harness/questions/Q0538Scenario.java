package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Q0538: {@code net/minecraft/server/WorldLoader#m_214362_} (load).
 *
 * <p>Covers {@code patches/net/minecraft/server/WorldLoader.java.patch#1.1}:
 * using {@code DataPackRegistriesHooks.getDataPackRegistries()} instead of vanilla
 * {@code RegistryDataLoader.WORLDGEN_REGISTRIES}.
 */
public final class Q0538Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0538";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PackRepository packRepo = new PackRepository(consumer -> {});
        WorldDataConfiguration dataConfig = new WorldDataConfiguration(DataPackConfig.DEFAULT, FeatureFlags.DEFAULT_FLAGS);
        WorldLoader.PackConfig packConfig = new WorldLoader.PackConfig(packRepo, dataConfig, true, true);
        WorldLoader.InitConfig initConfig = new WorldLoader.InitConfig(packConfig, Commands.CommandSelection.DEDICATED, 2);

        boolean hasBiomeModifiers = WorldLoader.load(
                initConfig,
                context -> new WorldLoader.DataLoadOutput<>(Lifecycle.stable(), context.datapackDimensions()),
                (resourceManager, serverResources, layers, data) ->
                        layers.compositeAccess().registry(ForgeRegistries.Keys.BIOME_MODIFIERS).isPresent(),
                Runnable::run,
                Runnable::run
        ).join();

        JsonObject out = new JsonObject();
        out.addProperty("hasBiomeModifiersRegistry", hasBiomeModifiers);
        ctx.recordReturn("WorldLoader.load", out);
    }
}
