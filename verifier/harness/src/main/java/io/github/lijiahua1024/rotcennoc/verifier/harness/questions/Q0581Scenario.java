package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0581: {@code net/minecraft/server/level/ServerPlayer#m_182294_} (drop).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#21.1}
 * ({@code onDroppedByPlayer}, stopping item use on drop) and {@code #21.2}
 * ({@code ForgeHooks.onPlayerTossEvent}).
 */
public final class Q0581Scenario implements QuestionScenario {
    private static final ResourceLocation NO_DROP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0581_no_drop_item");
    private static final ResourceLocation USABLE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0581_usable_item");

    @Override
    public String questionId() {
        return "Q0581";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item noDropItem = getOrRegisterNoDropItem();
        Item usableItem = getOrRegisterUsableItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0581Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] cancelToss = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ItemTossEvent event) -> {
                if (event.getPlayer() != player) {
                    return;
                }
                if (cancelToss[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("count", event.getEntity().getItem().getCount());
                ctx.recordEvent("ItemTossEvent", ev);
            });

            // Empty hand.
            player.getInventory().clearContent();
            runCase(ctx, level, player, currentCase, cancelToss, "empty_hand", false, false);

            // Blocked by IForgeItem#onDroppedByPlayer.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(noDropItem, 1));
            runCase(ctx, level, player, currentCase, cancelToss, "blocked_by_item", false, false);

            // Using single item -> drop(false) stops using.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(usableItem, 1));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            runCase(ctx, level, player, currentCase, cancelToss, "using_single_drop_one", false, false);

            // Using stack of 2 -> drop(false) keeps using.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(usableItem, 2));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            runCase(ctx, level, player, currentCase, cancelToss, "using_two_drop_one", false, false);

            // Using stack of 2 -> drop(true) stops using.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(usableItem, 2));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            runCase(ctx, level, player, currentCase, cancelToss, "using_two_drop_all", true, false);

            // Using offhand item -> drop(true) on main hand keeps offhand active (covers branch#3 IF_ACMPNE taken).
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(usableItem, 2));
            player.startUsingItem(InteractionHand.OFF_HAND);
            runCase(ctx, level, player, currentCase, cancelToss, "using_offhand_drop_main", true, false);

            // Toss canceled.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 3));
            runCase(ctx, level, player, currentCase, cancelToss, "toss_canceled", false, true);

            // Toss allowed.
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 3));
            runCase(ctx, level, player, currentCase, cancelToss, "toss_allowed", false, false);
        } finally {
            player.stopUsingItem();
            player.getInventory().clearContent();
            clearItems(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                String[] currentCase, boolean[] cancelToss,
                                String caseName, boolean dropStack, boolean cancel) {
        currentCase[0] = caseName;
        cancelToss[0] = cancel;
        boolean dropped = player.drop(dropStack);
        boolean stillUsing = player.isUsingItem();
        int remaining = player.getMainHandItem().getCount();
        player.stopUsingItem();
        clearItems(level);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dropped", dropped);
        out.addProperty("stillUsing", stillUsing);
        out.addProperty("remaining", remaining);
        ctx.recordReturn("ServerPlayer.drop", out);
    }

    private static void clearItems(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterNoDropItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(NO_DROP_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(NO_DROP_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean onDroppedByPlayer(ItemStack stack, Player player) {
                    return false;
                }
            };
            Registry.register(builtinItems, NO_DROP_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterUsableItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(USABLE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(USABLE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().stacksTo(16)) {
                @Override
                public int getUseDuration(ItemStack stack) {
                    return 100;
                }

                @Override
                public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
                    player.startUsingItem(hand);
                    return InteractionResultHolder.consume(player.getItemInHand(hand));
                }
            };
            Registry.register(builtinItems, USABLE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
