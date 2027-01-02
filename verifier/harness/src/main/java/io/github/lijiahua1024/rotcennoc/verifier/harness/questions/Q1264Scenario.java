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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1264: {@code net/minecraft/world/level/block/PumpkinBlock#m_6227_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/PumpkinBlock.java.patch#1.1}:
 * checking {@code stack.canPerformAction(ToolActions.SHEARS_CARVE)} instead of {@code stack.is(Items.SHEARS)}.
 */
public final class Q1264Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHEARS_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1264_custom_carver");
    private static final BlockPos PUMPKIN_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1264";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCarver = getOrRegisterCustomCarver();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1264Player", PUMPKIN_POS.south(), GameType.SURVIVAL, ctx);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(PUMPKIN_POS), Direction.NORTH, PUMPKIN_POS, false);
        try {
            runCase(level, ctx, player, hit, "custom_carver", new ItemStack(customCarver));
            runCase(level, ctx, player, hit, "stick_fails", new ItemStack(Items.STICK));
        } finally {
            for (Entity e : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                e.discard();
            }
            level.setBlock(PUMPKIN_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, ServerPlayer player,
                                BlockHitResult hit, String caseName, ItemStack held) {
        level.setBlock(PUMPKIN_POS, Blocks.PUMPKIN.defaultBlockState(), Block.UPDATE_CLIENTS);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        InteractionResult result = level.getBlockState(PUMPKIN_POS)
                .use(level, player, InteractionHand.MAIN_HAND, hit);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(PUMPKIN_POS).getBlock()).toString());
        ctx.recordReturn("PumpkinBlock.use", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCarver() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SHEARS_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SHEARS_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(16)) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.SHEARS_CARVE;
                }
            };
            itemReg.register(CUSTOM_SHEARS_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
