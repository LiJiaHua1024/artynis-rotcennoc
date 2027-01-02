package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0896: {@code net/minecraft/world/entity/monster/piglin/PiglinAi#canAdmire}.
 *
 * <p>Covers {@code PiglinAi.java.patch#3.1}: using {@code stack.isPiglinCurrency()} instead of
 * hardcoded {@code isBarterCurrency(stack)}. Invoked via public {@link Piglin#mobInteract}.
 */
public final class Q0896Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CURRENCY_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0896_piglin_currency");

    @Override
    public String questionId() {
        return "Q0896";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCurrency = getOrRegisterCustomCurrency();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0896Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        // Case 1: adult piglin + custom currency (catches #3.1).
        runCase(ctx, level, player, "custom_currency_adult", new ItemStack(customCurrency), false, false, false);

        // Case 2: adult piglin + vanilla gold ingot.
        runCase(ctx, level, player, "gold_ingot_adult", new ItemStack(Items.GOLD_INGOT), false, false, false);

        // Case 3: adult piglin + non-currency stone.
        runCase(ctx, level, player, "stone_adult", new ItemStack(Items.STONE), false, false, false);

        // Case 4: baby piglin + custom currency (isAdult == false).
        runCase(ctx, level, player, "custom_currency_baby", new ItemStack(customCurrency), true, false, false);

        // Case 5: adult piglin already admiring item (isAdmiringItem == true).
        runCase(ctx, level, player, "custom_currency_admiring", new ItemStack(customCurrency), false, true, false);

        // Case 6: adult piglin with admiring disabled (isAdmiringDisabled == true).
        runCase(ctx, level, player, "custom_currency_disabled", new ItemStack(customCurrency), false, false, true);
    }

    private static void runCase(
            ScenarioContext ctx,
            ServerLevel level,
            ServerPlayer player,
            String caseName,
            ItemStack stack,
            boolean baby,
            boolean admiringItem,
            boolean admiringDisabled) {
        Piglin piglin = EntityType.PIGLIN.create(level);
        if (piglin == null) {
            throw new IllegalStateException("Failed to create Piglin for Q0896");
        }
        try {
            piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            piglin.setBaby(baby);
            if (admiringItem) {
                piglin.getBrain().setMemoryWithExpiry(MemoryModuleType.ADMIRING_ITEM, true, 120L);
            }
            if (admiringDisabled) {
                piglin.getBrain().setMemoryWithExpiry(MemoryModuleType.ADMIRING_DISABLED, true, 120L);
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, stack.copy());
            InteractionResult result = piglin.mobInteract(player, InteractionHand.MAIN_HAND);
            boolean holdingOffhand = !piglin.getItemInHand(InteractionHand.OFF_HAND).isEmpty();
            boolean nowAdmiring = piglin.getBrain().hasMemoryValue(MemoryModuleType.ADMIRING_ITEM);

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("result", result.name());
            out.addProperty("holdingOffhand", holdingOffhand);
            out.addProperty("nowAdmiring", nowAdmiring);
            out.addProperty("remainingCount", player.getItemInHand(InteractionHand.MAIN_HAND).getCount());
            ctx.recordReturn("PiglinAi.canAdmire", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            piglin.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCurrency() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CURRENCY_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CURRENCY_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties()) {
                @Override
                public boolean isPiglinCurrency(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(CUSTOM_CURRENCY_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
