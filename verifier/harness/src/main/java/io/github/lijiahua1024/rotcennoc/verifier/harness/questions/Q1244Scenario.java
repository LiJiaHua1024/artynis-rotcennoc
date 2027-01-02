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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1244: {@code net/minecraft/world/level/block/FlowerPotBlock#m_6227_} (use).
 *
 * <p>Covers both Forge changes:
 * <ul>
 *   <li>#2.1: looks up full pot via {@code getEmptyPot().fullPots} instead of vanilla {@code POTTED_BY_CONTENT}</li>
 *   <li>#3.1: restores {@code getEmptyPot().defaultBlockState()} instead of hardcoded {@code Blocks.FLOWER_POT}</li>
 * </ul>
 */
public final class Q1244Scenario implements QuestionScenario {
    private static final BlockPos POT_POS = QuestionArena.ORIGIN;
    private static final ResourceLocation CUSTOM_EMPTY_POT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1244_custom_empty_pot");
    private static final ResourceLocation CUSTOM_FULL_POT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1244_custom_full_pot");

    @Override
    public String questionId() {
        return "Q1244";
    }

    @Override
    @SuppressWarnings("deprecation")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        FlowerPotBlock[] customPots = getOrRegisterCustomPots();
        FlowerPotBlock customEmptyPot = customPots[0];
        FlowerPotBlock customFullPot = customPots[1];

        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1244Player", QuestionArena.ORIGIN.east(), GameType.SURVIVAL, ctx);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(POT_POS), Direction.UP, POT_POS, false);

        try {
            // Case 1 (#2.1, BlockItem true + plant match): vanilla flower pot + poppy.
            level.setBlock(POT_POS, Blocks.FLOWER_POT.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.POPPY, 2));
            InteractionResult r1 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "vanilla_empty_pot_poppy", r1, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));

            // Case 2 (#2.1, BlockItem true + non-plant fallback): vanilla flower pot + stone.
            level.setBlock(POT_POS, Blocks.FLOWER_POT.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
            InteractionResult r2 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "vanilla_empty_pot_stone", r2, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));

            // Case 3 (#2.1, BlockItem false): vanilla flower pot + stick.
            level.setBlock(POT_POS, Blocks.FLOWER_POT.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK, 2));
            InteractionResult r3 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "vanilla_empty_pot_stick", r3, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));

            // Case 4 (#2.1 + getEmptyPot null branch): custom empty pot with registered plant mapping.
            level.setBlock(POT_POS, customEmptyPot.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS, 2));
            InteractionResult r4 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "custom_empty_pot_mapped_plant", r4, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));

            // Case 5 (#3.1 + getEmptyPot non-null branch): custom full pot restores customEmptyPot, not Blocks.FLOWER_POT.
            level.setBlock(POT_POS, customFullPot.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            InteractionResult r5 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "custom_full_pot_remove_plant", r5, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));

            // Case 6 (full pot + another plantable BlockItem): remains full pot.
            level.setBlock(POT_POS, customFullPot.defaultBlockState(), 3);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DANDELION, 1));
            InteractionResult r6 = level.getBlockState(POT_POS).use(level, player, InteractionHand.MAIN_HAND, hit);
            recordCase(ctx, "custom_full_pot_dandelion", r6, level.getBlockState(POT_POS),
                    player.getItemInHand(InteractionHand.MAIN_HAND));
        } finally {
            player.getInventory().clearContent();
            level.setBlock(POT_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static FlowerPotBlock[] getOrRegisterCustomPots() {
        Block existingEmpty = ForgeRegistries.BLOCKS.getValue(CUSTOM_EMPTY_POT_ID);
        Block existingFull = ForgeRegistries.BLOCKS.getValue(CUSTOM_FULL_POT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_EMPTY_POT_ID)
                && ForgeRegistries.BLOCKS.containsKey(CUSTOM_FULL_POT_ID)
                && existingEmpty instanceof FlowerPotBlock emptyPot
                && existingFull instanceof FlowerPotBlock fullPot) {
            return new FlowerPotBlock[]{emptyPot, fullPot};
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            FlowerPotBlock customEmptyPot = new FlowerPotBlock(
                    null, () -> Blocks.AIR, BlockBehaviour.Properties.copy(Blocks.FLOWER_POT));
            blockReg.register(CUSTOM_EMPTY_POT_ID, customEmptyPot);

            FlowerPotBlock customFullPot = new FlowerPotBlock(
                    () -> customEmptyPot, () -> Blocks.POPPY, BlockBehaviour.Properties.copy(Blocks.FLOWER_POT));
            blockReg.register(CUSTOM_FULL_POT_ID, customFullPot);

            customEmptyPot.addPlant(
                    ForgeRegistries.BLOCKS.getKey(Blocks.OAK_PLANKS),
                    () -> customFullPot);
            return new FlowerPotBlock[]{customEmptyPot, customFullPot};
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, InteractionResult result,
                                   BlockState stateAfter, ItemStack handAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(stateAfter.getBlock()).toString());
        out.addProperty("handItem", BuiltInRegistries.ITEM.getKey(handAfter.getItem()).toString());
        out.addProperty("handCount", handAfter.getCount());
        ctx.recordReturn("FlowerPotBlock.use", out);
    }
}
