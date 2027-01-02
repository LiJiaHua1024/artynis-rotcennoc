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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0742: {@code net/minecraft/world/entity/LivingEntity#m_21329_} (updatingUsingItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#49.1}:
 * calls {@code ForgeHooks.canContinueUsing(useItem, handStack)} instead of vanilla item comparison.
 */
public final class Q0742Scenario implements QuestionScenario {
    private static final ResourceLocation CONTINUE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0742_continue_use_item");

    @Override
    public String questionId() {
        return "Q0742";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item continueItem = getOrRegisterContinueItem();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: swapped to STICK while canContinueUsing returns true -> Forge keeps using, vanilla stops.
            currentCase[0] = "swap_to_stick_continue";
            runCase(ctx, level, currentCase[0], new ItemStack(continueItem), new ItemStack(Items.STICK));

            // Case 2: swapped to DIRT while canContinueUsing returns false -> stops using.
            currentCase[0] = "swap_to_dirt_stop";
            runCase(ctx, level, currentCase[0], new ItemStack(continueItem), new ItemStack(Items.DIRT));

            // Case 3: identical stack -> continues using.
            currentCase[0] = "same_stack_continue";
            ItemStack same = new ItemStack(continueItem);
            runCase(ctx, level, currentCase[0], same, same);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                ItemStack startStack, ItemStack swapStack) {
        Pig pig = new Pig(EntityType.PIG, level);
        try {
            pig.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5D);
            pig.setItemInHand(InteractionHand.MAIN_HAND, startStack);
            pig.startUsingItem(InteractionHand.MAIN_HAND);
            boolean usingBefore = pig.isUsingItem();
            pig.setItemInHand(InteractionHand.MAIN_HAND, swapStack);
            pig.tick();
            boolean usingAfter = pig.isUsingItem();

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("usingBefore", usingBefore);
            out.addProperty("usingAfter", usingAfter);
            ctx.recordReturn("LivingEntity.updatingUsingItem", out);
        } finally {
            pig.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterContinueItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CONTINUE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CONTINUE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getUseDuration(ItemStack stack) {
                    return 100;
                }

                @Override
                public boolean canContinueUsing(ItemStack oldStack, ItemStack newStack) {
                    boolean sameItem = newStack.is(oldStack.getItem());
                    boolean isStick = newStack.is(Items.STICK);
                    TestHooks.emit("Q0742.canContinueUsing", "sameItem", sameItem, "isStick", isStick);
                    return sameItem || isStick;
                }
            };
            itemReg.register(CONTINUE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
