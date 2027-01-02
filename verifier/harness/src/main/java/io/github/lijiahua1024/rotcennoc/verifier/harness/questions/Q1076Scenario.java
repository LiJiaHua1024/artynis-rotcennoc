package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1076: {@code net/minecraft/world/item/MinecartItem#m_6225_} (useOn).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/MinecartItem.java.patch#2.1}:
 * querying {@code BaseRailBlock#getRailDirection(state, level, pos, null)} instead of the raw shape property.
 */
public final class Q1076Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1076_ascending_rail");

    @Override
    public String questionId() {
        return "Q1076";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        RailBlock customRail = getOrRegisterCustomRail();
        Holder.Reference<Block> holder = BuiltInRegistries.BLOCK
                .getHolderOrThrow(BuiltInRegistries.BLOCK.getResourceKey(customRail).orElseThrow());
        List<TagKey<Block>> origTags = new ArrayList<>();
        holder.tags().forEach(origTags::add);
        List<TagKey<Block>> railTags = new ArrayList<>(origTags);
        if (!railTags.contains(BlockTags.RAILS)) {
            railTags.add(BlockTags.RAILS);
        }

        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1076Player", QuestionArena.ORIGIN.offset(2, 0, 0), GameType.SURVIVAL, ctx);

        try {
            holder.bindTags(railTags);

            // Case 1: flat blockstate property, but getRailDirection returns ASCENDING_EAST (+0.5 Y offset on Forge).
            runCase(level, player, "custom_rail_ascending_override",
                    customRail.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), ctx);

            // Case 2: vanilla flat rail (+0.0625 Y offset).
            runCase(level, player, "vanilla_flat_rail",
                    Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), ctx);

            // Case 3: non-rail block returns FAIL.
            runCase(level, player, "non_rail_fail", Blocks.STONE.defaultBlockState(), ctx);
        } finally {
            holder.bindTags(origTags);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(QuestionArena.ORIGIN, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, String caseName,
                                BlockState blockState, ScenarioContext ctx) {
        BlockPos pos = QuestionArena.ORIGIN;
        level.setBlock(pos, blockState, 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MINECART));
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        UseOnContext useCtx = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);

        try {
            InteractionResult result = Items.MINECART.useOn(useCtx);
            List<AbstractMinecart> carts = level.getEntitiesOfClass(AbstractMinecart.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("result", result.name());
            out.addProperty("cartCount", carts.size());
            if (!carts.isEmpty()) {
                out.addProperty("relativeY", NbtJson.d(carts.get(0).getY() - pos.getY()));
            }
            out.addProperty("remainingItems", player.getItemInHand(InteractionHand.MAIN_HAND).getCount());
            ctx.recordReturn("MinecartItem.useOn", out);
        } finally {
            for (AbstractMinecart cart : level.getEntitiesOfClass(AbstractMinecart.class, QuestionArena.ARENA_BOX)) {
                cart.discard();
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static RailBlock getOrRegisterCustomRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing instanceof RailBlock rail) {
            return rail;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            RailBlock rail = new RailBlock(BlockBehaviour.Properties.copy(Blocks.RAIL)) {
                @Override
                public RailShape getRailDirection(BlockState state, BlockGetter world, BlockPos pos,
                                                  AbstractMinecart cart) {
                    return RailShape.ASCENDING_EAST;
                }
            };
            blockReg.register(CUSTOM_RAIL_ID, rail);
            return rail;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
