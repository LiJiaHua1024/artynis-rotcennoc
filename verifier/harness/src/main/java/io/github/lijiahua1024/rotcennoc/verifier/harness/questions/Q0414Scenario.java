package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockSourceImpl;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0414: {@code net/minecraft/core/dispenser/DispenseItemBehavior#m_123402_} (bootStrap).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/core/dispenser/DispenseItemBehavior.java.patch}:
 * <ul>
 *   <li>#1.1: bucket dispense calls 5-arg {@code emptyContents(..., ItemStack)}</li>
 *   <li>#2.1: flint-and-steel dispense checks {@code isFlammable} and calls {@code onCaughtFire}</li>
 * </ul>
 */
public final class Q0414Scenario implements QuestionScenario {
    private static final ResourceLocation BUCKET_TRUE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0414_bucket_true");
    private static final ResourceLocation BUCKET_FALSE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0414_bucket_false");
    private static final ResourceLocation FLAMMABLE_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0414_flammable_block");
    private static final ResourceLocation DISPENSER_HELPER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0414_dispenser_helper");
    private static final BlockPos DISPENSER_POS = QuestionArena.ORIGIN;
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN.east();

    @Override
    public String questionId() {
        return "Q0414";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item bucketTrue = getOrRegisterBucket(BUCKET_TRUE_ID, true);
        Item bucketFalse = getOrRegisterBucket(BUCKET_FALSE_ID, false);
        Block flammableBlock = getOrRegisterFlammableBlock();

        DispenserBlock helper = getOrRegisterDispenserHelper();
        DispenseItemBehavior bucketBehavior = lookupDispenseMethod(helper, new ItemStack(Items.WATER_BUCKET));
        DispenseItemBehavior flintBehavior = lookupDispenseMethod(helper, new ItemStack(Items.FLINT_AND_STEEL));

        cleanup(level);
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            BlockState dispenserState = Blocks.DISPENSER.defaultBlockState()
                    .setValue(DispenserBlock.FACING, Direction.EAST);
            level.setBlock(DISPENSER_POS, dispenserState, 3);
            BlockSourceImpl source = new BlockSourceImpl(level, DISPENSER_POS);

            // Case 1 (#1.1 true): bucket behavior calls 5-arg emptyContents(..., stack).
            currentCase[0] = "bucket_empty_true";
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            ItemStack resBucketTrue = bucketBehavior.dispense(source, new ItemStack(bucketTrue));
            record(ctx, currentCase[0], resBucketTrue, level.getBlockState(TARGET_POS));

            // Case 2 (#1.1 false): 5-arg emptyContents returns false -> fallback dispense.
            currentCase[0] = "bucket_empty_false";
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            ItemStack resBucketFalse = bucketBehavior.dispense(source, new ItemStack(bucketFalse));
            record(ctx, currentCase[0], resBucketFalse, level.getBlockState(TARGET_POS));

            // Case 3 (#2.1 non-TNT flammable): calls onCaughtFire and does NOT remove block.
            currentCase[0] = "flint_custom_flammable";
            level.setBlock(TARGET_POS, flammableBlock.defaultBlockState(), 3);
            ItemStack resFlammable = flintBehavior.dispense(source, new ItemStack(Items.FLINT_AND_STEEL));
            record(ctx, currentCase[0], resFlammable, level.getBlockState(TARGET_POS));

            // Case 4 (#2.1 TNT): calls onCaughtFire and removes TNT block.
            currentCase[0] = "flint_tnt";
            level.setBlock(TARGET_POS, Blocks.TNT.defaultBlockState(), 3);
            ItemStack resTnt = flintBehavior.dispense(source, new ItemStack(Items.FLINT_AND_STEEL));
            record(ctx, currentCase[0], resTnt, level.getBlockState(TARGET_POS));
            discardPrimedTnt(level);

            // Case 5 (#2.1 non-flammable): stone -> neither fire nor removal.
            currentCase[0] = "flint_stone";
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 3);
            ItemStack resStone = flintBehavior.dispense(source, new ItemStack(Items.FLINT_AND_STEEL));
            record(ctx, currentCase[0], resStone, level.getBlockState(TARGET_POS));

            // Case 6 (air): places fire.
            currentCase[0] = "flint_air";
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            ItemStack resAir = flintBehavior.dispense(source, new ItemStack(Items.FLINT_AND_STEEL));
            record(ctx, currentCase[0], resAir, level.getBlockState(TARGET_POS));
        } finally {
            cleanup(level);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack result, BlockState targetAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("result", NbtJson.itemStack(result));
        out.addProperty("targetAfter", targetAfter.toString());
        ctx.recordReturn("DispenseItemBehavior.bootStrap", out);
    }

    private static void discardPrimedTnt(ServerLevel level) {
        for (PrimedTnt tnt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
            tnt.discard();
        }
    }

    private static void cleanup(ServerLevel level) {
        discardPrimedTnt(level);
        level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(DISPENSER_POS, Blocks.AIR.defaultBlockState(), 3);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterBucket(ResourceLocation id, boolean returnsTrue) {
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (ForgeRegistries.ITEMS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item bucket = returnsTrue
                    ? new BucketItem(() -> Fluids.WATER, new Item.Properties().stacksTo(1)) {
                        @Override
                        public boolean emptyContents(Player player, Level world, BlockPos pos,
                                                     BlockHitResult hit, ItemStack container) {
                            TestHooks.emit("Q0414.emptyContents5", "result", true,
                                    "hasContainer", container != null && !container.isEmpty());
                            return true;
                        }
                    }
                    : new BucketItem(() -> Fluids.WATER, new Item.Properties().stacksTo(1)) {
                        @Override
                        public boolean emptyContents(Player player, Level world, BlockPos pos,
                                                     BlockHitResult hit, ItemStack container) {
                            TestHooks.emit("Q0414.emptyContents5", "result", false,
                                    "hasContainer", container != null && !container.isEmpty());
                            return false;
                        }
                    };
            itemReg.register(id, bucket);
            return bucket;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterFlammableBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FLAMMABLE_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FLAMMABLE_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean isFlammable(BlockState state, BlockGetter getter, BlockPos pos, Direction direction) {
                    return true;
                }

                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos,
                                         Direction face, LivingEntity igniter) {
                    TestHooks.emit("Q0414.onCaughtFire",
                            "face", face == null ? "null" : face.getName(),
                            "igniterNull", igniter == null);
                }
            };
            blockReg.register(FLAMMABLE_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static DispenseItemBehavior lookupDispenseMethod(DispenserBlock helper, ItemStack stack) {
        return ((HelperDispenser) helper).lookup(stack);
    }

    @SuppressWarnings("unchecked")
    private static DispenserBlock getOrRegisterDispenserHelper() {
        Block existing = ForgeRegistries.BLOCKS.getValue(DISPENSER_HELPER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(DISPENSER_HELPER_ID) && existing instanceof HelperDispenser helper) {
            return helper;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            HelperDispenser helper = new HelperDispenser();
            blockReg.register(DISPENSER_HELPER_ID, helper);
            return helper;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class HelperDispenser extends DispenserBlock {
        HelperDispenser() {
            super(BlockBehaviour.Properties.copy(Blocks.DISPENSER));
        }

        DispenseItemBehavior lookup(ItemStack stack) {
            return this.getDispenseMethod(stack);
        }
    }
}
