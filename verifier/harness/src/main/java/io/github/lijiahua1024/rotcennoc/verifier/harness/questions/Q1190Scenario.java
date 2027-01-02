package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1190: {@code net/minecraft/world/level/block/BeehiveBlock#m_6227_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BeehiveBlock.java.patch#3.1}:
 * checking {@code stack.canPerformAction(ToolActions.SHEARS_HARVEST)} instead of {@code stack.is(Items.SHEARS)}.
 */
public final class Q1190Scenario implements QuestionScenario {
    private static final ResourceLocation SHEAR_ACTION_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1190_shear_action_item");
    private static final BlockPos HIVE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1190";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customShears = getOrRegisterItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1190Player", QuestionArena.ORIGIN.east(), GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, level, player, "custom_shear_action", new ItemStack(customShears));
            runCase(ctx, level, player, "stick", new ItemStack(Items.STICK));
        } finally {
            player.getInventory().clearContent();
            level.setBlock(HIVE_POS, Blocks.AIR.defaultBlockState(), 3);
            clearItems(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                String caseName, ItemStack tool) {
        clearItems(level);
        BlockState fullHive = Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL, 5);
        level.setBlock(HIVE_POS, fullHive, 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        BlockHitResult hit = new BlockHitResult(
                new Vec3(HIVE_POS.getX() + 0.5, HIVE_POS.getY() + 0.5, HIVE_POS.getZ() + 0.5),
                Direction.UP, HIVE_POS, false);
        InteractionResult res = Blocks.BEEHIVE.use(fullHive, level, HIVE_POS, player, InteractionHand.MAIN_HAND, hit);
        int honeyAfter = level.getBlockState(HIVE_POS).getValue(BeehiveBlock.HONEY_LEVEL);
        clearItems(level);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.addProperty("honeyAfter", honeyAfter);
        ctx.recordReturn("BeehiveBlock.use", out);
    }

    private static void clearItems(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(SHEAR_ACTION_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(SHEAR_ACTION_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(20)) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.SHEARS_HARVEST;
                }
            };
            Registry.register(builtinItems, SHEAR_ACTION_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
