package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Q0986: {@code net/minecraft/world/inventory/AbstractContainerMenu#getQuickCraftPlaceCount}.
 *
 * <p>Covers {@code AbstractContainerMenu.java.patch#5.1}: using {@code stack.getMaxStackSize()}
 * instead of {@code stack.getItem().getMaxStackSize()} in clone mode ({@code mode == 2}).
 */
public final class Q0986Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0986";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SimpleContainer container = new SimpleContainer(3);
        Set<Slot> slots = new LinkedHashSet<>();
        slots.add(new Slot(container, 0, 0, 0));
        slots.add(new Slot(container, 1, 18, 0));
        slots.add(new Slot(container, 2, 36, 0));

        // TestStackSizeItem has base stacksTo(32) but returns 16 when count >= 16.
        ItemStack largeStack = new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 20);
        ItemStack smallStack = new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 8);

        recordPlaceCount(ctx, "clone_large_stack", slots, 2, largeStack);
        recordPlaceCount(ctx, "clone_small_stack", slots, 2, smallStack);
        recordPlaceCount(ctx, "even_split_large_stack", slots, 0, largeStack);
        recordPlaceCount(ctx, "single_large_stack", slots, 1, largeStack);
        recordPlaceCount(ctx, "default_mode_large_stack", slots, 3, largeStack);
    }

    private static void recordPlaceCount(ScenarioContext ctx, String caseName,
                                         Set<Slot> slots, int mode, ItemStack stack) {
        int count = AbstractContainerMenu.getQuickCraftPlaceCount(slots, mode, stack);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mode", mode);
        out.addProperty("stackCount", stack.getCount());
        out.addProperty("placeCount", count);
        ctx.recordReturn("AbstractContainerMenu.getQuickCraftPlaceCount", out);
    }
}
