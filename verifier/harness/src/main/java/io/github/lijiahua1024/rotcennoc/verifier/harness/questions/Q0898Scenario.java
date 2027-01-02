package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.piglin.StopHoldingItemIfNoLongerAdmiring;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0898: {@code net/minecraft/world/entity/monster/piglin/StopHoldingItemIfNoLongerAdmiring#m_257718_} (create).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/StopHoldingItemIfNoLongerAdmiring.java.patch#1.1}:
 * checks {@code canPerformAction(ToolActions.SHIELD_BLOCK)} instead of {@code is(Items.SHIELD)}.
 */
public final class Q0898Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHIELD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0898_custom_shield_action");

    @Override
    public String questionId() {
        return "Q0898";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customShield = getOrRegisterCustomShield();
        BehaviorControl<Piglin> behavior = StopHoldingItemIfNoLongerAdmiring.create();

        // Case 1: custom item performing SHIELD_BLOCK -> Forge returns false (keeps holding), vanilla returns true.
        runCase(ctx, level, behavior, "custom_shield_action", new ItemStack(customShield));

        // Case 2: vanilla shield -> false.
        runCase(ctx, level, behavior, "vanilla_shield", new ItemStack(Items.SHIELD));

        // Case 3: non-shield item -> true (covers false branch of !canPerformAction).
        runCase(ctx, level, behavior, "non_shield_gold", new ItemStack(Items.GOLD_INGOT));

        // Case 4: empty offhand -> false (covers !isEmpty false branch).
        runCase(ctx, level, behavior, "empty_offhand", ItemStack.EMPTY);
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, BehaviorControl<Piglin> behavior,
                                String caseName, ItemStack offhand) {
        Piglin piglin = EntityType.PIGLIN.create(level);
        if (piglin == null) {
            throw new IllegalStateException("Failed to create Piglin");
        }
        try {
            piglin.setImmuneToZombification(true);
            piglin.getBrain().eraseMemory(MemoryModuleType.ADMIRING_ITEM);
            piglin.setItemInHand(InteractionHand.OFF_HAND, offhand);
            boolean started = behavior.tryStart(level, piglin, 0L);

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("started", started);
            out.addProperty("offhandEmptyAfter", piglin.getOffhandItem().isEmpty());
            ctx.recordReturn("StopHoldingItemIfNoLongerAdmiring.create", out);
        } finally {
            piglin.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomShield() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SHIELD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SHIELD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.SHIELD_BLOCK;
                }
            };
            itemReg.register(CUSTOM_SHIELD_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
