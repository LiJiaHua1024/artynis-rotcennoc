package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Q1393: {@code net/minecraft/world/level/storage/loot/LootTable#m_230922_} (getRandomItems).
 *
 * <p>Covers {@code LootTable.java.patch#4.1}: calling
 * {@code ForgeHooks.modifyLoot(this.getLootTableId(), list, context)}. Note that injecting a
 * Global Loot Modifier without datapack resources or package-private
 * {@code ForgeInternalHandler.getLootModifierManager()} is not available inside the scenario sandbox.
 */
public final class Q1393Scenario implements QuestionScenario {
    private static final ResourceLocation TEST_TABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "blocks/test_break_block");

    @Override
    public String questionId() {
        return "Q1393";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        LootTable table = server.getLootData().getLootTable(TEST_TABLE_ID);
        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(QuestionArena.ORIGIN))
                .withParameter(LootContextParams.TOOL, ItemStack.EMPTY)
                .withParameter(LootContextParams.BLOCK_STATE, Blocks.STONE.defaultBlockState())
                .create(LootContextParamSets.BLOCK);

        List<ItemStack> items = table.getRandomItems(params, 1393L);
        JsonArray arr = new JsonArray();
        for (ItemStack s : items) {
            arr.add(NbtJson.itemStack(s));
        }
        JsonObject out = new JsonObject();
        out.addProperty("tableId", TEST_TABLE_ID.toString());
        out.addProperty("itemCount", items.size());
        out.add("items", arr);
        ctx.recordReturn("LootTable.getRandomItems", out);
    }
}
