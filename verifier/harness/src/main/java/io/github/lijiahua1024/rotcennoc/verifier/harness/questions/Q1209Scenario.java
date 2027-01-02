package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1209: {@code net/minecraft/world/level/block/ChorusFlowerBlock#m_213898_} (randomTick).
 *
 * <p>Covers {@code #1.1} ({@code onCropsGrowPre}), {@code #1.2} and {@code #2.1}
 * ({@code Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON}), and {@code #3.1} ({@code onCropsGrowPost}).
 */
public final class Q1209Scenario implements QuestionScenario {
    private static final BlockPos FLOWER_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1209";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MappedRegistry<Block> blockReg = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        Map<TagKey<Block>, List<Holder<Block>>> origTags = new LinkedHashMap<>();
        BuiltInRegistries.BLOCK.getTags().forEach(pair -> {
            List<Holder<Block>> holders = new ArrayList<>();
            pair.getSecond().forEach(holders::add);
            origTags.put(pair.getFirst(), holders);
        });
        Map<TagKey<Block>, List<Holder<Block>>> modTags = new LinkedHashMap<>();
        origTags.forEach((k, v) -> modTags.put(k, new ArrayList<>(v)));
        List<Holder<Block>> growTag = modTags.computeIfAbsent(
                Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, k -> new ArrayList<>());
        Holder<Block> stoneHolder = Blocks.STONE.builtInRegistryHolder();
        if (!growTag.contains(stoneHolder)) {
            growTag.add(stoneHolder);
        }

        final Event.Result[] preResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        final boolean[] capturing = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            blockReg.bindTags(modTags);

            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (!capturing[0]) {
                    return;
                }
                event.setResult(preResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("CropGrowEvent.Pre", ev);
            });
            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (!capturing[0]) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ctx.recordEvent("CropGrowEvent.Post", ev);
            });

            // Case 1 (#1.1): Pre denied -> no growth, no Post.
            clearBox(level);
            level.setBlock(FLOWER_POS.below(), Blocks.STONE.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stone_deny_pre", 0, Event.Result.DENY);

            // Case 2 (#1.2 + #3.1): STONE in CHORUS_ADDITIONALLY_GROWS_ON directly under flower.
            clearBox(level);
            level.setBlock(FLOWER_POS.below(), Blocks.STONE.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stone_allow", 0, Event.Result.DEFAULT);

            // Case 3 (#2.1): STONE in CHORUS_ADDITIONALLY_GROWS_ON under CHORUS_PLANT stem.
            clearBox(level);
            level.setBlock(FLOWER_POS.below(2), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(FLOWER_POS.below(), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stem_on_stone_s0", 0, Event.Result.DEFAULT, 0L);

            clearBox(level);
            level.setBlock(FLOWER_POS.below(2), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(FLOWER_POS.below(), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stem_on_stone_s1", 0, Event.Result.DEFAULT, 1L);

            clearBox(level);
            level.setBlock(FLOWER_POS.below(2), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(FLOWER_POS.below(), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stem_on_stone_s42", 0, Event.Result.DEFAULT, 42L);

            // Case 3b: END_STONE under stem (covers branch#9 IFNE line 58 taken).
            clearBox(level);
            level.setBlock(FLOWER_POS.below(2), Blocks.END_STONE.defaultBlockState(), 2);
            level.setBlock(FLOWER_POS.below(), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stem_on_end_stone", 0, Event.Result.DEFAULT, 1L);

            // Case 3c: DIRT under stem (covers branch#10 IFEQ line 58 taken).
            clearBox(level);
            level.setBlock(FLOWER_POS.below(2), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(FLOWER_POS.below(), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "stem_on_dirt", 0, Event.Result.DEFAULT, 1L);

            // Case 3d (#2.1): 4-block stem above tagged STONE so j == 4; only flag1 == true allows random.nextInt(5) == 4.
            // Place stem at dy=0..3 and flower at dy=4 over tagged STONE at dy=-1 to avoid digging deeper than -1.
            BlockPos tallFlower = FLOWER_POS.above(4);
            int tallGrown = 0;
            int tallGrewUp = 0;
            int tallAged = 0;
            for (long s = 0; s < 30; s++) {
                clearBox(level);
                level.setBlock(FLOWER_POS.below(), Blocks.STONE.defaultBlockState(), 2);
                for (int h = 0; h < 4; h++) {
                    level.setBlock(FLOWER_POS.above(h), Blocks.CHORUS_PLANT.defaultBlockState(), 2);
                }
                BlockState flower = Blocks.CHORUS_FLOWER.defaultBlockState().setValue(ChorusFlowerBlock.AGE, 0);
                level.setBlock(tallFlower, flower, 2);
                currentCase[0] = "tall_stem_stone";
                preResult[0] = Event.Result.DEFAULT;
                capturing[0] = false;
                Blocks.CHORUS_FLOWER.randomTick(flower, level, tallFlower, RandomSource.create(s));
                BlockState after = level.getBlockState(tallFlower);
                if (after.is(Blocks.CHORUS_PLANT)) {
                    tallGrown++;
                } else if (after.hasProperty(ChorusFlowerBlock.AGE) && after.getValue(ChorusFlowerBlock.AGE) > 0) {
                    tallAged++;
                }
                if (level.getBlockState(tallFlower.above()).is(Blocks.CHORUS_FLOWER)) {
                    tallGrewUp++;
                }
            }
            JsonObject tallOut = new JsonObject();
            tallOut.addProperty("case", "tall_stem_stone");
            tallOut.addProperty("tallGrown", tallGrown);
            tallOut.addProperty("tallGrewUp", tallGrewUp);
            tallOut.addProperty("tallAged", tallAged);
            ctx.recordReturn("ChorusFlowerBlock.randomTick", tallOut);

            // Case 4: vanilla END_STONE base.
            clearBox(level);
            level.setBlock(FLOWER_POS.below(), Blocks.END_STONE.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "end_stone", 0, Event.Result.DEFAULT, 42L);

            // Case 5: age 5 (does not grow).
            clearBox(level);
            level.setBlock(FLOWER_POS.below(), Blocks.END_STONE.defaultBlockState(), 2);
            runCase(ctx, level, preResult, currentCase, capturing, "age_5", 5, Event.Result.DEFAULT, 42L);
        } finally {
            capturing[0] = false;
            blockReg.bindTags(origTags);
            clearBox(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level,
                                Event.Result[] preResult, String[] currentCase, boolean[] capturing,
                                String caseName, int age, Event.Result result) {
        runCase(ctx, level, preResult, currentCase, capturing, caseName, age, result, 42L);
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level,
                                Event.Result[] preResult, String[] currentCase, boolean[] capturing,
                                String caseName, int age, Event.Result result, long rngSeed) {
        BlockState flower = Blocks.CHORUS_FLOWER.defaultBlockState().setValue(ChorusFlowerBlock.AGE, age);
        level.setBlock(FLOWER_POS, flower, 2);
        currentCase[0] = caseName;
        preResult[0] = result;
        capturing[0] = true;
        Blocks.CHORUS_FLOWER.randomTick(flower, level, FLOWER_POS, RandomSource.create(rngSeed));
        capturing[0] = false;
        BlockState after = level.getBlockState(FLOWER_POS);
        BlockState above = level.getBlockState(FLOWER_POS.above());
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("originBlock", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
        out.addProperty("originAge", after.hasProperty(ChorusFlowerBlock.AGE) ? after.getValue(ChorusFlowerBlock.AGE) : -1);
        out.addProperty("aboveBlock", BuiltInRegistries.BLOCK.getKey(above.getBlock()).toString());
        ctx.recordReturn("ChorusFlowerBlock.randomTick", out);
    }

    private static void clearBox(ServerLevel level) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 7; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos p = FLOWER_POS.offset(dx, dy, dz);
                    BlockState target = dy == -1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    if (level.getBlockState(p) != target) {
                        level.setBlock(p, target, 2);
                    }
                }
            }
        }
    }
}
