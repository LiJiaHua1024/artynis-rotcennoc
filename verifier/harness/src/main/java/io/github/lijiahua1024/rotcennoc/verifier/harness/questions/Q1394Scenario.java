package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.functions.LootItemFunctionType;
import net.minecraft.world.level.storage.loot.functions.LootItemFunctions;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1394: {@code net/minecraft/world/level/storage/loot/LootTable#m_287228_} (getRandomItems).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/storage/loot/LootTable.java.patch#3.2}:
 * {@code this.getRandomItems(params).forEach(consumer)} collects all pools before invoking the
 * consumer (so Forge Global Loot Modifiers can inspect the full drop list), whereas vanilla streams
 * each pool directly into {@code consumer}.
 */
public final class Q1394Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1394";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        List<String> trace = new ArrayList<>();
        LootItemFunction.Builder pool2Marker = () -> new LootItemFunction() {
            @Override
            public LootItemFunctionType getType() {
                return LootItemFunctions.SET_COUNT;
            }

            @Override
            public ItemStack apply(ItemStack stack, LootContext context) {
                trace.add("pool2_func");
                return stack;
            }
        };

        LootTable table = LootTable.lootTable()
                .withPool(LootPool.lootPool()
                        .name("pool_one")
                        .setRolls(ConstantValue.exactly(1.0f))
                        .add(LootItem.lootTableItem(Items.APPLE)))
                .withPool(LootPool.lootPool()
                        .name("pool_two")
                        .setRolls(ConstantValue.exactly(1.0f))
                        .add(LootItem.lootTableItem(Items.BREAD).apply(pool2Marker)))
                .build();

        LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
        table.getRandomItems(params, stack ->
                trace.add("consume:" + BuiltInRegistries.ITEM.getKey(stack.getItem())));

        JsonArray arr = new JsonArray();
        for (String step : trace) {
            arr.add(step);
        }
        JsonObject out = new JsonObject();
        out.add("trace", arr);
        ctx.recordReturn("LootTable.getRandomItems", out);
    }
}
