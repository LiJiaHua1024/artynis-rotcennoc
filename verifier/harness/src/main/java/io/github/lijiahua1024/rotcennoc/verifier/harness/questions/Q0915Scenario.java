package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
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
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0915: {@code net/minecraft/world/entity/player/Player#m_36157_} (interactOn).
 *
 * <p>Covers all 3 Forge edits in {@code patches/net/minecraft/world/entity/player/Player.java.patch}:
 * <ul>
 *   <li>#17.1: {@code ForgeHooks.onInteractEntity} early return when canceled</li>
 *   <li>#18.1: {@code ForgeEventFactory.onPlayerDestroyItem} when {@code entity.interact} empties the hand in survival</li>
 *   <li>#19.1: {@code ForgeEventFactory.onPlayerDestroyItem} when {@code item.interactLivingEntity} empties the hand in survival</li>
 * </ul>
 */
public final class Q0915Scenario implements QuestionScenario {
    private static final ResourceLocation CONSUME_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0915_consume_item");

    @Override
    public String questionId() {
        return "Q0915";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item consumeItem = getOrRegisterConsumeItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0915Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelInteract = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerInteractEvent.EntityInteract event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("hand", event.getHand().name());
                data.addProperty("cancel", cancelInteract[0]);
                ctx.recordEvent("PlayerInteractEvent.EntityInteract", data);
                if (cancelInteract[0]) {
                    event.setCancellationResult(InteractionResult.FAIL);
                    event.setCanceled(true);
                }
            });

            events.on((PlayerDestroyItemEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("hand", event.getHand() == null ? "null" : event.getHand().name());
                data.add("original", NbtJson.itemStack(event.getOriginal()));
                ctx.recordEvent("PlayerDestroyItemEvent", data);
            });

            Pig entityConsumePig = new Pig(EntityType.PIG, level) {
                @Override
                public InteractionResult mobInteract(Player p, InteractionHand hand) {
                    p.getItemInHand(hand).shrink(1);
                    return InteractionResult.SUCCESS;
                }
            };
            Pig passPig = new Pig(EntityType.PIG, level) {
                @Override
                public InteractionResult mobInteract(Player p, InteractionHand hand) {
                    return InteractionResult.PASS;
                }
            };
            try {
                // Case 1 (#17.1): canceled EntityInteract returns FAIL and skips mobInteract.
                currentCase[0] = "entity_interact_canceled";
                cancelInteract[0] = true;
                player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 1));
                recordResult(ctx, currentCase[0], player.interactOn(entityConsumePig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 2 (#18.1): survival entity.interact consumes last item -> fires PlayerDestroyItemEvent.
                currentCase[0] = "entity_interact_destroy_survival";
                cancelInteract[0] = false;
                player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 1));
                recordResult(ctx, currentCase[0], player.interactOn(entityConsumePig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 3 (#18.1 branch): survival entity.interact leaves 1 item -> no destroy event.
                currentCase[0] = "entity_interact_partial_survival";
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
                recordResult(ctx, currentCase[0], player.interactOn(entityConsumePig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 4 (#18.1 branch): creative entity.interact -> no destroy event.
                currentCase[0] = "entity_interact_creative";
                player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 1));
                recordResult(ctx, currentCase[0], player.interactOn(entityConsumePig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 5 (#19.1): survival item.interactLivingEntity consumes last item -> fires PlayerDestroyItemEvent.
                currentCase[0] = "item_interact_destroy_survival";
                player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(consumeItem, 1));
                recordResult(ctx, currentCase[0], player.interactOn(passPig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 6 (#19.1 branch): survival item.interactLivingEntity leaves 1 item -> no destroy event.
                currentCase[0] = "item_interact_partial_survival";
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(consumeItem, 2));
                recordResult(ctx, currentCase[0], player.interactOn(passPig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));

                // Case 7 (#19.1 branch): creative item.interactLivingEntity -> no destroy event.
                currentCase[0] = "item_interact_creative";
                player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(consumeItem, 1));
                recordResult(ctx, currentCase[0], player.interactOn(passPig, InteractionHand.MAIN_HAND),
                        player.getItemInHand(InteractionHand.MAIN_HAND));
            } finally {
                entityConsumePig.discard();
                passPig.discard();
            }
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, InteractionResult res, ItemStack remaining) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.add("remaining", NbtJson.itemStack(remaining));
        ctx.recordReturn("Player.interactOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterConsumeItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CONSUME_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CONSUME_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target,
                                                              InteractionHand hand) {
                    stack.shrink(1);
                    return InteractionResult.SUCCESS;
                }
            };
            itemReg.register(CONSUME_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
