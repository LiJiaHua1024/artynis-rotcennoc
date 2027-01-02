package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;

import java.util.List;

/**
 * Q0526: {@code net/minecraft/server/MinecraftServer#m_246048_} (configurePackRepository).
 *
 * <p>Covers {@code patches/net/minecraft/server/MinecraftServer.java.patch#18.1}, {@code #18.2},
 * and {@code #18.3}: loads mod resource packs into {@link PackRepository}, appends mod packs to
 * {@link DataPackConfig}, and selects mod packs in safe mode.
 */
public final class Q0526Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0526";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: safeMode = true -> loads mod packs, adds to DataPackConfig, selects mod packs.
        PackRepository safeRepo = new PackRepository();
        DataPackConfig safeConfig = new DataPackConfig(List.of("vanilla"), List.of());
        WorldDataConfiguration safeOut = MinecraftServer.configurePackRepository(
                safeRepo, safeConfig, true, FeatureFlags.VANILLA_SET);
        record(ctx, "safe_mode", safeRepo, safeConfig, safeOut);

        // Case 2: safeMode = false -> loads mod packs and adds to DataPackConfig.
        PackRepository normalRepo = new PackRepository();
        DataPackConfig normalConfig = new DataPackConfig(List.of("vanilla"), List.of());
        WorldDataConfiguration normalOut = MinecraftServer.configurePackRepository(
                normalRepo, normalConfig, false, FeatureFlags.VANILLA_SET);
        record(ctx, "normal_mode", normalRepo, normalConfig, normalOut);
    }

    private static void record(ScenarioContext ctx, String caseName, PackRepository repo,
                               DataPackConfig inputConfig, WorldDataConfiguration outputConfig) {
        boolean hasModInInputConfig = inputConfig.getEnabled().stream().anyMatch(s -> s.startsWith("mod:"));
        boolean hasModInOutputConfig = outputConfig.dataPacks().getEnabled().stream().anyMatch(s -> s.startsWith("mod:"));
        boolean hasModSelected = repo.getSelectedIds().stream().anyMatch(s -> s.startsWith("mod:"));
        boolean hasModAvailable = repo.getAvailableIds().stream().anyMatch(s -> s.startsWith("mod:"));
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasModInInputConfig", hasModInInputConfig);
        out.addProperty("hasModInOutputConfig", hasModInOutputConfig);
        out.addProperty("hasModSelected", hasModSelected);
        out.addProperty("hasModAvailable", hasModAvailable);
        ctx.recordReturn("MinecraftServer.configurePackRepository", out);
    }
}
