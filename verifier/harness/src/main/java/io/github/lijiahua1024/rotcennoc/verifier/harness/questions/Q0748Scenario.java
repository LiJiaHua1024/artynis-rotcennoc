package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0748: {@code net/minecraft/world/entity/LivingEntity#m_5810_} (stopUsingItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#56.1}:
 * invokes {@code this.useItem.onStopUsing(this, this.useItemRemaining)} when using a non-empty item.
 */
public final class Q0748Scenario implements QuestionScenario {
    private static final ResourceLocation STOP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0748_stop_using_item");

    @Override
    public String questionId() {
        return "Q0748";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item stopItem = getOrRegisterStopItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0748Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: actively using non-empty custom item -> calls onStopUsing.
            currentCase[0] = "using_non_empty";
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(stopItem));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            boolean wasUsing1 = player.isUsingItem();
            player.stopUsingItem();
            record(ctx, currentCase[0], wasUsing1, player.isUsingItem());

            // Case 2: not using item -> isUsingItem() false branch.
            currentCase[0] = "not_using";
            boolean wasUsing2 = player.isUsingItem();
            player.stopUsingItem();
            record(ctx, currentCase[0], wasUsing2, player.isUsingItem());

            // Case 3: using item that was shrunk to empty -> !useItem.isEmpty() false branch.
            currentCase[0] = "using_emptied";
            ItemStack stack = new ItemStack(stopItem);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            stack.setCount(0);
            boolean wasUsing3 = player.isUsingItem();
            player.stopUsingItem();
            record(ctx, currentCase[0], wasUsing3, player.isUsingItem());
        } finally {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean wasUsing, boolean stillUsing) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("wasUsing", wasUsing);
        out.addProperty("stillUsing", stillUsing);
        ctx.recordReturn("LivingEntity.stopUsingItem", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterStopItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(STOP_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(STOP_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public int getUseDuration(ItemStack stack) {
                    return 40;
                }

                @Override
                public InteractionResultHolder<ItemStack> use(Level world, Player p, InteractionHand hand) {
                    p.startUsingItem(hand);
                    return InteractionResultHolder.consume(p.getItemInHand(hand));
                }

                @Override
                public void onStopUsing(ItemStack stack, LivingEntity entity, int count) {
                    TestHooks.emit("Q0748.onStopUsing", "count", count);
                }
            };
            itemReg.register(STOP_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
