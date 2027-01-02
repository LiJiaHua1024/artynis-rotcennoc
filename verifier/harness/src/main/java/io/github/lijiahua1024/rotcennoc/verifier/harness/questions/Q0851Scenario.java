package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q0851: {@code net/minecraft/world/entity/item/ItemEntity#m_32026_} (areMergable).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/item/ItemEntity.java.patch#8.1}:
 * {@code else if (!a.areCapsCompatible(b)) return false;}.
 */
public final class Q0851Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0851";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int prev = TestHooks.defaultItemCapValue;
        try {
            TestHooks.defaultItemCapValue = 1;
            ItemStack cap1 = new ItemStack(TestMod.TEST_CAP_ITEM.get());
            TestHooks.defaultItemCapValue = 2;
            ItemStack cap2a = new ItemStack(TestMod.TEST_CAP_ITEM.get());
            ItemStack cap2b = new ItemStack(TestMod.TEST_CAP_ITEM.get());

            record(ctx, "different_caps", ItemEntity.areMergable(cap1, cap2a));
            record(ctx, "same_caps", ItemEntity.areMergable(cap2a, cap2b));
            record(ctx, "vanilla_same_item", ItemEntity.areMergable(new ItemStack(Items.APPLE, 1), new ItemStack(Items.APPLE, 1)));
            record(ctx, "vanilla_different_item", ItemEntity.areMergable(new ItemStack(Items.APPLE, 1), new ItemStack(Items.BREAD, 1)));
        } finally {
            TestHooks.defaultItemCapValue = prev;
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean mergable) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mergable", mergable);
        ctx.recordReturn("ItemEntity.areMergable", out);
    }
}
