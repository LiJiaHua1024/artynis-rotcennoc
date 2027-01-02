package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1352: {@code net/minecraft/world/level/levelgen/feature/Feature#m_159747_} (isStone).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/levelgen/feature/Feature.java.patch#1.1}:
 * checks {@link Tags.Blocks#STONE} instead of vanilla {@code BlockTags.BASE_STONE_OVERWORLD}.
 */
public final class Q1352Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1352";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MappedRegistry<Block> blockReg = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        Map<TagKey<Block>, List<Holder<Block>>> originalTags = snapshotTags(blockReg);
        Map<TagKey<Block>, List<Holder<Block>>> updatedTags = new LinkedHashMap<>();
        for (Map.Entry<TagKey<Block>, List<Holder<Block>>> entry : originalTags.entrySet()) {
            updatedTags.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        List<Holder<Block>> stoneTag = updatedTags.computeIfAbsent(Tags.Blocks.STONE, k -> new ArrayList<>());
        Holder<Block> goldHolder = Blocks.GOLD_BLOCK.builtInRegistryHolder();
        if (!stoneTag.contains(goldHolder)) {
            stoneTag.add(goldHolder);
        }
        originalTags.putIfAbsent(Tags.Blocks.STONE, List.of());

        try {
            blockReg.bindTags(updatedTags);
            record(ctx, "gold_in_forge_stone_tag", FeatureAccess.check(Blocks.GOLD_BLOCK.defaultBlockState()));
            record(ctx, "vanilla_stone", FeatureAccess.check(Blocks.STONE.defaultBlockState()));
            record(ctx, "vanilla_dirt", FeatureAccess.check(Blocks.DIRT.defaultBlockState()));
        } finally {
            blockReg.bindTags(originalTags);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean isStone) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isStone", isStone);
        ctx.recordReturn("Feature.isStone", out);
    }

    private static Map<TagKey<Block>, List<Holder<Block>>> snapshotTags(MappedRegistry<Block> registry) {
        Map<TagKey<Block>, List<Holder<Block>>> snapshot = new LinkedHashMap<>();
        registry.getTags().forEach(pair -> {
            List<Holder<Block>> list = new ArrayList<>();
            pair.getSecond().forEach(list::add);
            snapshot.put(pair.getFirst(), list);
        });
        return snapshot;
    }

    private static final class FeatureAccess extends Feature<NoneFeatureConfiguration> {
        private FeatureAccess() {
            super(NoneFeatureConfiguration.CODEC);
        }

        static boolean check(BlockState state) {
            return isStone(state);
        }

        @Override
        public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
            return false;
        }
    }
}
