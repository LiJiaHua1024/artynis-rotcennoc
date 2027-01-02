package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q1025: {@code net/minecraft/world/item/BundleItem#m_142305_} (overrideOtherStackedOnMe).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BundleItem.java.patch#2.1}:
 * {@code if (bundle.getCount() != 1) return false;}.
 */
public final class Q1025Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1025";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1025Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        // Case 1 (taken branch): stacked bundle (count == 2) must return false without mutating items.
        ItemStack stackedBundle = new ItemStack(Items.BUNDLE, 2);
        runCase(ctx, "count_two_blocked", stackedBundle, new ItemStack(Items.DIRT, 1), ClickAction.SECONDARY, player);

        // Case 2 (notTaken branch): single bundle inserts dirt.
        ItemStack singleBundle = new ItemStack(Items.BUNDLE, 1);
        runCase(ctx, "count_one_insert", singleBundle, new ItemStack(Items.DIRT, 1), ClickAction.SECONDARY, player);

        // Case 3: single bundle with empty cursor extracts dirt.
        runCase(ctx, "count_one_extract", singleBundle, ItemStack.EMPTY, ClickAction.SECONDARY, player);

        // Case 4: primary click returns false.
        runCase(ctx, "count_one_primary", new ItemStack(Items.BUNDLE, 1), new ItemStack(Items.DIRT, 1),
                ClickAction.PRIMARY, player);
    }

    private static void runCase(ScenarioContext ctx, String caseName, ItemStack bundle, ItemStack initialCarried,
                                ClickAction action, ServerPlayer player) {
        SimpleContainer container = new SimpleContainer(1);
        container.setItem(0, bundle);
        Slot slot = new Slot(container, 0, 0, 0);
        final ItemStack[] carried = new ItemStack[]{initialCarried};
        SlotAccess access = new SlotAccess() {
            @Override
            public ItemStack get() {
                return carried[0];
            }

            @Override
            public boolean set(ItemStack stack) {
                carried[0] = stack;
                return true;
            }
        };

        boolean returned = bundle.overrideOtherStackedOnMe(carried[0], slot, action, player, access);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.add("bundle", NbtJson.itemStack(bundle));
        out.add("carried", NbtJson.itemStack(carried[0]));
        ctx.recordReturn("BundleItem.overrideOtherStackedOnMe", out);
    }
}
