package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1277: {@code net/minecraft/world/level/block/StemBlock#m_213898_} (randomTick).
 *
 * <p>Covers all 5 edits in {@code StemBlock.java.patch#1}:
 * {@code isAreaLoaded}, {@code onCropsGrowPre}, inline age increment, {@code canSustainPlant},
 * and {@code onCropsGrowPost}.
 */
public final class Q1277Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SUSTAIN_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1277_sustain_stem_block");
    private static final BlockPos STEM_POS = QuestionArena.ORIGIN;
    private static final BlockPos FAR_UNLOADED = new BlockPos(300_000, 100, 300_000);

    @Override
    public String questionId() {
        return "Q1277";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customSustain = getOrRegisterCustomSustainBlock();
        final String[] currentCase = new String[]{""};
        final Event.Result[] preDecision = new Event.Result[]{Event.Result.DEFAULT};
        final int[] postCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (!STEM_POS.equals(event.getPos())) {
                    return;
                }
                event.setResult(preDecision[0]);
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("CropGrowEvent.Pre", data);
            });

            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (!STEM_POS.equals(event.getPos())) {
                    return;
                }
                postCount[0]++;
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                if (event.getState().hasProperty(StemBlock.AGE)) {
                    data.addProperty("eventAge", event.getState().getValue(StemBlock.AGE));
                }
                if (event.getOriginalState().hasProperty(StemBlock.AGE)) {
                    data.addProperty("originalEventAge", event.getOriginalState().getValue(StemBlock.AGE));
                }
                ctx.recordEvent("CropGrowEvent.Post", data);
            });

            // Case 1 (#1.1): Unloaded area returns early without loading neighbor chunk.
            currentCase[0] = "unloaded_area";
            preDecision[0] = Event.Result.ALLOW;
            boolean loadedBefore = level.getChunkSource().hasChunk(FAR_UNLOADED.getX() >> 4, FAR_UNLOADED.getZ() >> 4);
            BlockState stemAge6 = Blocks.MELON_STEM.defaultBlockState().setValue(StemBlock.AGE, 6);
            stemAge6.randomTick(level, FAR_UNLOADED, RandomSource.create(1L));
            boolean loadedAfter = level.getChunkSource().hasChunk(FAR_UNLOADED.getX() >> 4, FAR_UNLOADED.getZ() >> 4);
            JsonObject unloadedOut = new JsonObject();
            unloadedOut.addProperty("case", currentCase[0]);
            unloadedOut.addProperty("loadedBefore", loadedBefore);
            unloadedOut.addProperty("loadedAfter", loadedAfter);
            ctx.recordReturn("StemBlock.randomTick", unloadedOut);

            level.setBlock(STEM_POS.above(2), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);

            // Case 2 (#1.2, #1.3, #1.5): Age 6 + Pre ALLOW -> grows to age 7 and fires Post.
            runStemCase(level, ctx, currentCase, preDecision, postCount,
                    "age6_allow", 6, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), Event.Result.ALLOW);

            // Case 3 (#1.2 deny): Age 6 + Pre DENY -> stays age 6, no Post.
            runStemCase(level, ctx, currentCase, preDecision, postCount,
                    "age6_deny", 6, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), Event.Result.DENY);

            // Case 4 (#1.4 true): Age 7 surrounded by custom canSustainPlant block -> spawns MELON on Forge.
            runStemCase(level, ctx, currentCase, preDecision, postCount,
                    "age7_custom_sustain_allow", 7, customSustain.defaultBlockState(), Blocks.AIR.defaultBlockState(), Event.Result.ALLOW);

            // Case 5 (#1.4 false): Age 7 surrounded by plain stone -> no melon placed.
            runStemCase(level, ctx, currentCase, preDecision, postCount,
                    "age7_stone_allow", 7, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), Event.Result.ALLOW);

            // Case 6: Age 7 with occupied horizontal neighbors -> no melon placed.
            runStemCase(level, ctx, currentCase, preDecision, postCount,
                    "age7_occupied_allow", 7, customSustain.defaultBlockState(), Blocks.STONE.defaultBlockState(), Event.Result.ALLOW);
        } finally {
            clearArena(level);
        }
    }

    private static void runStemCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                    Event.Result[] preDecision, int[] postCount, String caseName,
                                    int age, BlockState floorBlock, BlockState sideBlock, Event.Result decision) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            level.setBlock(STEM_POS.relative(d).below(), floorBlock, Block.UPDATE_CLIENTS);
            level.setBlock(STEM_POS.relative(d), sideBlock, Block.UPDATE_CLIENTS);
        }
        level.setBlock(STEM_POS.below(), Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_CLIENTS);
        BlockState stem = Blocks.MELON_STEM.defaultBlockState().setValue(StemBlock.AGE, age);
        level.setBlock(STEM_POS, stem, Block.UPDATE_CLIENTS);

        currentCase[0] = caseName;
        preDecision[0] = decision;
        postCount[0] = 0;

        stem.randomTick(level, STEM_POS, RandomSource.create(1277L));

        BlockState afterStem = level.getBlockState(STEM_POS);
        int melonCount = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (level.getBlockState(STEM_POS.relative(d)).is(Blocks.MELON)) {
                melonCount++;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(afterStem.getBlock()).toString());
        if (afterStem.hasProperty(StemBlock.AGE)) {
            out.addProperty("ageAfter", afterStem.getValue(StemBlock.AGE));
        }
        out.addProperty("melonCount", melonCount);
        out.addProperty("postEvents", postCount[0]);
        ctx.recordReturn("StemBlock.randomTick", out);
    }

    private static void clearArena(ServerLevel level) {
        level.setBlock(STEM_POS.above(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(STEM_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(STEM_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            level.setBlock(STEM_POS.relative(d), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(STEM_POS.relative(d).below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomSustainBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SUSTAIN_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SUSTAIN_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter world, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_SUSTAIN_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
