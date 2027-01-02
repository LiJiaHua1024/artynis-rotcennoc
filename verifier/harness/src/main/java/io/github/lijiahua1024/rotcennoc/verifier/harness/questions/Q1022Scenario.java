package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Optional;

/**
 * Q1022: {@code net/minecraft/world/item/BucketItem#m_7203_} (use).
 *
 * <p>Covers all 3 edits in {@code patches/net/minecraft/world/item/BucketItem.java.patch}:
 * <ul>
 *   <li>#1.3: {@code ForgeEventFactory.onBucketUse(...)}</li>
 *   <li>#2.1: {@code bucketpickup.getPickupSound(blockstate1)}</li>
 *   <li>#3.1: {@code canBlockContainFluid(...)} and 5-arg {@code emptyContents(..., itemstack)}</li>
 * </ul>
 */
public final class Q1022Scenario implements QuestionScenario {
    private static final ResourceLocation PICKUP_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1022_pickup_block");
    private static final ResourceLocation LAVA_CONTAINER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1022_lava_container");
    private static final BlockPos TARGET = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1022";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block pickupBlock = getOrRegisterPickupBlock();
        Block lavaContainer = getOrRegisterLavaContainer();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1022Player", TARGET.offset(0, 0, 2), GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final String[] lastSound = new String[]{"none"};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0]);
             QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtPosition e) -> {
                if (e.getSound() != null && e.getSound().value() != null) {
                    lastSound[0] = e.getSound().value().getLocation().toString();
                }
            });
            events.on((PlayLevelSoundEvent.AtEntity e) -> {
                if (e.getSound() != null && e.getSound().value() != null) {
                    lastSound[0] = e.getSound().value().getLocation().toString();
                }
            });
            events.on((FillBucketEvent e) -> {
                if (e.getEntity() != player) {
                    return;
                }
                eventFired[0] = true;
                if ("fill_event_allow_override".equals(currentCase[0])) {
                    e.setFilledBucket(new ItemStack(Items.GOLD_INGOT));
                    e.setResult(Event.Result.ALLOW);
                } else if ("fill_event_cancel".equals(currentCase[0])) {
                    e.setCanceled(true);
                }
            });

            // Case 1 (#1.3 override): FillBucketEvent sets custom result.
            runUseCase(level, player, "fill_event_allow_override", Blocks.WATER.defaultBlockState(),
                    new ItemStack(Items.BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Case 2 (#1.3 cancel): FillBucketEvent canceled.
            runUseCase(level, player, "fill_event_cancel", Blocks.WATER.defaultBlockState(),
                    new ItemStack(Items.BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Case 3 (#2.1): custom BucketPickup returning BELL_BLOCK from state-sensitive getPickupSound.
            runUseCase(level, player, "pickup_state_sensitive_sound", pickupBlock.defaultBlockState(),
                    new ItemStack(Items.BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Case 4 (#3.1): lava bucket aimed at custom LiquidBlockContainer accepting lava.
            runUseCase(level, player, "empty_lava_into_container", lavaContainer.defaultBlockState(),
                    new ItemStack(Items.LAVA_BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Case 5 (miss branch): looking straight up into air.
            runUseCase(level, player, "miss_air", Blocks.AIR.defaultBlockState(),
                    new ItemStack(Items.BUCKET), true, currentCase, lastSound, eventFired, ctx);

            // Case 6: water bucket on stone (not a LiquidBlockContainer).
            runUseCase(level, player, "empty_water_on_stone", Blocks.STONE.defaultBlockState(),
                    new ItemStack(Items.WATER_BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Case 7: water bucket on lava-only container (canPlaceLiquid returns false).
            runUseCase(level, player, "empty_water_on_lava_container", lavaContainer.defaultBlockState(),
                    new ItemStack(Items.WATER_BUCKET), false, currentCase, lastSound, eventFired, ctx);

            // Direct emptyContents cases to cover Forge and vanilla branches.
            currentCase[0] = "empty_contents_cases";
            BucketItem emptyBucket = (BucketItem) Items.BUCKET;
            BucketItem waterBucket = (BucketItem) Items.WATER_BUCKET;
            BucketItem lavaBucket = (BucketItem) Items.LAVA_BUCKET;

            recordEmpty(ctx, "not_flowing",
                    emptyBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.BUCKET)));

            level.setBlock(TARGET, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(TARGET.south(), Blocks.STONE.defaultBlockState(), 3);
            BlockHitResult stoneHit = new BlockHitResult(Vec3.atCenterOf(TARGET), Direction.SOUTH, TARGET, false);
            recordEmpty(ctx, "blocked_with_hit_and_stone_neighbor",
                    waterBucket.emptyContents(player, level, TARGET, stoneHit, new ItemStack(Items.WATER_BUCKET)));
            recordEmpty(ctx, "blocked_null_hit",
                    waterBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.WATER_BUCKET)));

            level.setBlock(TARGET, lavaContainer.defaultBlockState(), 3);
            recordEmpty(ctx, "container_rejects_water",
                    waterBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.WATER_BUCKET)));
            recordEmpty(ctx, "container_accepts_lava",
                    lavaBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.LAVA_BUCKET)));

            level.setBlock(TARGET, Blocks.POPPY.defaultBlockState(), 3);
            recordEmpty(ctx, "replace_poppy",
                    waterBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.WATER_BUCKET)));

            level.setBlock(TARGET, Blocks.WATER.defaultBlockState(), 3);
            recordEmpty(ctx, "replace_water_source",
                    waterBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.WATER_BUCKET)));

            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 3);
            recordEmpty(ctx, "place_in_air",
                    waterBucket.emptyContents(player, level, TARGET, null, new ItemStack(Items.WATER_BUCKET)));

            ServerLevel nether = server.getLevel(Level.NETHER);
            if (nether != null) {
                BlockPos np = new BlockPos(0, 64, 0);
                BlockState prev = nether.getBlockState(np);
                try {
                    nether.setBlock(np, Blocks.AIR.defaultBlockState(), 3);
                    recordEmpty(ctx, "nether_vaporize_with_stack",
                            waterBucket.emptyContents(player, nether, np, null, new ItemStack(Items.WATER_BUCKET)));
                    nether.setBlock(np, Blocks.AIR.defaultBlockState(), 3);
                    recordEmpty(ctx, "nether_ultrawarm_null_stack",
                            waterBucket.emptyContents(player, nether, np, null, null));
                } finally {
                    nether.setBlock(np, prev, 3);
                }
            }
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET.south(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void recordEmpty(ScenarioContext ctx, String caseName, boolean result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("emptied", result);
        ctx.recordReturn("BucketItem.emptyContents", out);
    }

    private static void runUseCase(ServerLevel level, ServerPlayer player, String caseName, BlockState targetState,
                                   ItemStack stack, boolean missUp, String[] currentCase, String[] lastSound,
                                   boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        lastSound[0] = "none";
        eventFired[0] = false;
        level.setBlock(TARGET, targetState, 3);
        level.setBlock(TARGET.south(), Blocks.AIR.defaultBlockState(), 3);

        // Aim straight at TARGET south face (or straight up for MISS).
        player.setPos(TARGET.getX() + 0.5, TARGET.getY() + 0.5 - player.getEyeHeight(), TARGET.getZ() + 2.5);
        float yRot = 180.0F;
        float xRot = missUp ? -90.0F : 0.0F;
        player.setYRot(yRot);
        player.setXRot(xRot);
        player.yRotO = yRot;
        player.xRotO = xRot;
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        InteractionResultHolder<ItemStack> res = stack.getItem().use(level, player, InteractionHand.MAIN_HAND);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.getResult().name());
        out.addProperty("returnedItem", BuiltInRegistries.ITEM.getKey(res.getObject().getItem()).toString());
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("lastSound", lastSound[0]);
        out.addProperty("targetBlockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
        out.addProperty("southBlockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET.south()).getBlock()).toString());
        ctx.recordReturn("BucketItem.use", out);

        level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(TARGET.south(), Blocks.AIR.defaultBlockState(), 3);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterPickupBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(PICKUP_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(PICKUP_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new CustomPickupBlock(BlockBehaviour.Properties.copy(Blocks.STONE));
            blockReg.register(PICKUP_BLOCK_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterLavaContainer() {
        Block existing = ForgeRegistries.BLOCKS.getValue(LAVA_CONTAINER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(LAVA_CONTAINER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new CustomLavaContainerBlock(BlockBehaviour.Properties.copy(Blocks.STONE));
            blockReg.register(LAVA_CONTAINER_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class CustomPickupBlock extends Block implements BucketPickup {
        CustomPickupBlock(Properties properties) {
            super(properties);
        }

        @Override
        public ItemStack pickupBlock(LevelAccessor level, BlockPos pos, BlockState state) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 11);
            return new ItemStack(Items.WATER_BUCKET);
        }

        @Override
        public Optional<SoundEvent> getPickupSound() {
            return Optional.of(SoundEvents.BUCKET_FILL);
        }

        @Override
        public Optional<SoundEvent> getPickupSound(BlockState state) {
            return Optional.of(SoundEvents.BELL_BLOCK);
        }
    }

    private static final class CustomLavaContainerBlock extends Block implements LiquidBlockContainer {
        CustomLavaContainerBlock(Properties properties) {
            super(properties);
        }

        @Override
        public boolean canPlaceLiquid(BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
            return fluid == Fluids.LAVA;
        }

        @Override
        public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluidState) {
            if (fluidState.getType() == Fluids.LAVA) {
                level.setBlock(pos, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
                TestHooks.emit("Q1022.placeLiquid", "fluid", "lava");
                return true;
            }
            return false;
        }
    }
}
