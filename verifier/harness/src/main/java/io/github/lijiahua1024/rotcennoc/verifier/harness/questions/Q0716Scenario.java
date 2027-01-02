package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0716: {@code net/minecraft/world/entity/LivingEntity#m_142106_} (updateUsingItem).
 *
 * <p>Covers {@code #50.1} ({@code ForgeEventFactory.onItemUseTick} and {@code > 0} guard) and
 * {@code #50.2} ({@code --useItemRemaining <= 0}).
 */
public final class Q0716Scenario implements QuestionScenario {
    private static final ResourceLocation TICK_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0716_tick_item");

    @Override
    public String questionId() {
        return "Q0716";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item tickItem = getOrRegisterTickItem();
        UUID uuid = UUID.fromString("00000000-0000-4000-8000-000000000716");
        var player = new ServerPlayer(server, level, new GameProfile(uuid, "Q0716Player")) {
            @Override
            public void updateUsingItem(ItemStack stack) {
                super.updateUsingItem(stack);
            }
        };
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        final int[] forcedDuration = new int[]{-999};
        final int[] tickEvents = new int[]{0};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEntityUseItemEvent.Tick event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                tickEvents[0]++;
                if (forcedDuration[0] != -999) {
                    event.setDuration(forcedDuration[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("duration", event.getDuration());
                ctx.recordEvent("LivingEntityUseItemEvent.Tick", ev);
            });

            // Case 1 (#50.1 + #50.2): event sets duration to 0 -> Forge skips onUseTick and finishes (--0 == -1 <= 0).
            ItemStack stack1 = new ItemStack(tickItem);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack1);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            currentCase[0] = "force_zero";
            forcedDuration[0] = 0;
            tickEvents[0] = 0;
            player.updateUsingItem(stack1);
            record(ctx, currentCase[0], tickEvents[0], player.isUsingItem(), player.getUseItemRemainingTicks());
            player.stopUsingItem();

            // Case 2: normal tick with duration left unchanged.
            ItemStack stack2 = new ItemStack(tickItem);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack2);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            currentCase[0] = "normal_tick";
            forcedDuration[0] = -999;
            tickEvents[0] = 0;
            player.updateUsingItem(stack2);
            record(ctx, currentCase[0], tickEvents[0], player.isUsingItem(), player.getUseItemRemainingTicks());
            player.stopUsingItem();

            // Case 3: empty stack branch (!stack.isEmpty() false).
            currentCase[0] = "empty_stack";
            forcedDuration[0] = -999;
            tickEvents[0] = 0;
            player.updateUsingItem(ItemStack.EMPTY);
            record(ctx, currentCase[0], tickEvents[0], player.isUsingItem(), player.getUseItemRemainingTicks());
        } finally {
            player.stopUsingItem();
            player.getInventory().clearContent();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, int tickEvents, boolean stillUsing, int remaining) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("tickEvents", tickEvents);
        out.addProperty("stillUsing", stillUsing);
        out.addProperty("remaining", remaining);
        ctx.recordReturn("LivingEntity.updateUsingItem", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterTickItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(TICK_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(TICK_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getUseDuration(ItemStack stack) {
                    return 20;
                }

                @Override
                public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
                    player.startUsingItem(hand);
                    return InteractionResultHolder.consume(player.getItemInHand(hand));
                }

                @Override
                public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
                    stack.getOrCreateTag().putBoolean("finished", true);
                    return stack;
                }
            };
            Registry.register(builtinItems, TICK_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
