package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;

/**
 * Q1398: {@code net/minecraft/world/level/storage/loot/LootTable#getRandomItems(LootContext, Consumer)}.
 *
 * <p>Covers {@code LootTable.java.patch#3.3}: delegating to {@code getRandomItems(ctx).forEach(consumer)}
 * instead of streaming via {@code getRandomItemsRaw(ctx, createStackSplitter(...))}. On Forge the
 * table's visited-entry guard has already been popped before {@code consumer} runs, so a single
 * re-entrant {@code getRandomItemsRaw} inside the consumer produces items on Forge but is blocked
 * by the visited guard when #3.3 is reverted.
 */
public final class Q1398Scenario implements QuestionScenario {
    private static final ResourceLocation TABLE_ID = new ResourceLocation(TestMod.MOD_ID, "q1398_table");

    @Override
    public String questionId() {
        return "Q1398";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        LootTable table = LootTable.lootTable()
                .withPool(LootPool.lootPool().add(LootItem.lootTableItem(Items.APPLE)))
                .build();
        table.setLootTableId(TABLE_ID);

        LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
        LootContext lootCtx = new LootContext.Builder(params)
                .withOptionalRandomSeed(1398001L)
                .create(TABLE_ID);

        final int[] outerCount = new int[]{0};
        final int[] innerCount = new int[]{0};
        final boolean[] reentered = new boolean[]{false};

        table.getRandomItems(lootCtx, stack -> {
            outerCount[0]++;
            if (!reentered[0]) {
                reentered[0] = true;
                table.getRandomItemsRaw(lootCtx, innerStack -> innerCount[0]++);
            }
        });

        JsonObject out = new JsonObject();
        out.addProperty("outerCount", outerCount[0]);
        out.addProperty("innerCount", innerCount[0]);
        out.addProperty("reentered", reentered[0]);
        ctx.recordReturn("LootTable.getRandomItems", out);
    }
}
