package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraftforge.event.VanillaGameEvent;
import net.minecraftforge.event.entity.living.AnimalTameEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;

/**
 * Q0830: {@code net/minecraft/world/entity/animal/Wolf#m_6071_} (mobInteract).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#1.1: heals using {@code itemstack.getFoodProperties(this)} before shrinking the stack</li>
 *   <li>#1.2: emits {@code GameEvent.EAT} instead of calling {@code heal} after shrink</li>
 *   <li>#2.1: gates wild wolf taming behind {@code !ForgeEventFactory.onAnimalTame(this, player)}</li>
 * </ul>
 */
public final class Q0830Scenario implements QuestionScenario {
    private static final long WOLF_RNG_SEED = 20270102L;

    @Override
    public String questionId() {
        return "Q0830";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0830Player", QuestionArena.ORIGIN.east(), GameType.SURVIVAL, ctx);

        Wolf tamedWolf = null;
        Wolf wildWolfAllow = null;
        Wolf wildWolfCancel = null;

        final String[] currentCase = new String[]{""};
        final Wolf[] activeWolf = new Wolf[]{null};
        final boolean[] cancelTame = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingHealEvent event) -> {
                if (event.getEntity() != activeWolf[0]) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("amount", NbtJson.f(event.getAmount()));
                ctx.recordEvent("LivingHealEvent", data);
            });

            events.on((VanillaGameEvent event) -> {
                if (event.getCause() != activeWolf[0] || event.getVanillaEvent() != GameEvent.EAT) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("event", "EAT");
                ctx.recordEvent("VanillaGameEvent", data);
            });

            events.on((AnimalTameEvent event) -> {
                if (event.getAnimal() != activeWolf[0]) {
                    return;
                }
                if (cancelTame[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("tamer", event.getTamer().getGameProfile().getName());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("AnimalTameEvent", data);
            });

            // Case 1 (#1.1 + #1.2): tamed injured wolf fed vanilla beef.
            tamedWolf = spawnStillWolf(level, 0.5, 0.0, 0.5);
            tamedWolf.tame(player);
            tamedWolf.setHealth(4.0f);
            activeWolf[0] = tamedWolf;

            currentCase[0] = "tamed_feed_beef";
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BEEF, 2));
            InteractionResult feedRes = tamedWolf.mobInteract(player, InteractionHand.MAIN_HAND);
            recordFeed(ctx, currentCase[0], feedRes, tamedWolf.getHealth(),
                    player.getItemInHand(InteractionHand.MAIN_HAND).getCount());

            // Case 2 (#1.1 + #1.2): tamed injured wolf fed custom stack/entity-sensitive meat item (count=1).
            final FoodProperties vanillaFood = new FoodProperties.Builder().nutrition(1).saturationMod(0.1f).meat().build();
            final FoodProperties forgeFood = new FoodProperties.Builder().nutrition(5).saturationMod(0.1f).meat().build();
            Item customMeat = new Item(new Item.Properties().food(vanillaFood)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return !stack.isEmpty() && entity instanceof Wolf ? forgeFood : super.getFoodProperties(stack, entity);
                }
            };
            tamedWolf.setHealth(4.0f);
            currentCase[0] = "tamed_feed_custom_meat_last_item";
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(customMeat, 1));
            InteractionResult customFeedRes = tamedWolf.mobInteract(player, InteractionHand.MAIN_HAND);
            recordFeed(ctx, currentCase[0], customFeedRes, tamedWolf.getHealth(),
                    player.getItemInHand(InteractionHand.MAIN_HAND).getCount());

            // Case 3 (#2.1): wild wolf with deterministic RNG, AnimalTameEvent allowed.
            wildWolfAllow = spawnStillWolf(level, 2.5, 0.0, 0.5);
            wildWolfAllow.getRandom().setSeed(WOLF_RNG_SEED);
            activeWolf[0] = wildWolfAllow;
            cancelTame[0] = false;
            currentCase[0] = "wild_tame_allowed";
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BONE, 32));
            int allowAttempts = 0;
            InteractionResult lastAllowRes = InteractionResult.PASS;
            for (int i = 0; i < 20 && !wildWolfAllow.isTame(); i++) {
                allowAttempts++;
                lastAllowRes = wildWolfAllow.mobInteract(player, InteractionHand.MAIN_HAND);
            }
            recordTame(ctx, currentCase[0], lastAllowRes, allowAttempts, wildWolfAllow.isTame(),
                    player.getItemInHand(InteractionHand.MAIN_HAND).getCount());

            // Case 4 (#2.1): wild wolf with same deterministic RNG, AnimalTameEvent canceled.
            wildWolfCancel = spawnStillWolf(level, -1.5, 0.0, 0.5);
            wildWolfCancel.getRandom().setSeed(WOLF_RNG_SEED);
            activeWolf[0] = wildWolfCancel;
            cancelTame[0] = true;
            currentCase[0] = "wild_tame_canceled";
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BONE, 32));
            int cancelAttempts = 0;
            InteractionResult lastCancelRes = InteractionResult.PASS;
            for (int i = 0; i < 20 && !wildWolfCancel.isTame(); i++) {
                cancelAttempts++;
                lastCancelRes = wildWolfCancel.mobInteract(player, InteractionHand.MAIN_HAND);
            }
            recordTame(ctx, currentCase[0], lastCancelRes, cancelAttempts, wildWolfCancel.isTame(),
                    player.getItemInHand(InteractionHand.MAIN_HAND).getCount());
        } finally {
            player.getInventory().clearContent();
            if (tamedWolf != null && !tamedWolf.isRemoved()) {
                tamedWolf.discard();
            }
            if (wildWolfAllow != null && !wildWolfAllow.isRemoved()) {
                wildWolfAllow.discard();
            }
            if (wildWolfCancel != null && !wildWolfCancel.isRemoved()) {
                wildWolfCancel.discard();
            }
        }
    }

    private static Wolf spawnStillWolf(ServerLevel level, double dx, double dy, double dz) {
        Wolf wolf = EntityType.WOLF.create(level);
        if (wolf == null) {
            throw new IllegalStateException("Failed to create Wolf");
        }
        wolf.setPos(QuestionArena.ORIGIN.getX() + dx, QuestionArena.ORIGIN.getY() + dy, QuestionArena.ORIGIN.getZ() + dz);
        wolf.setNoAi(true);
        wolf.setNoGravity(true);
        level.addFreshEntity(wolf);
        return wolf;
    }

    private static void recordFeed(ScenarioContext ctx, String caseName, InteractionResult result,
                                   float healthAfter, int handCountAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("healthAfter", NbtJson.f(healthAfter));
        out.addProperty("handCountAfter", handCountAfter);
        ctx.recordReturn("Wolf.mobInteract", out);
    }

    private static void recordTame(ScenarioContext ctx, String caseName, InteractionResult result,
                                   int attempts, boolean tamed, int bonesLeft) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("attempts", attempts);
        out.addProperty("tamed", tamed);
        out.addProperty("bonesLeft", bonesLeft);
        ctx.recordReturn("Wolf.mobInteract", out);
    }
}
