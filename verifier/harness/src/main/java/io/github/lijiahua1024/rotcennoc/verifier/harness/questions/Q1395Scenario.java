package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.functions.LootItemFunctionType;
import net.minecraft.world.level.storage.loot.functions.LootItemFunctions;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1395: {@code net/minecraft/world/level/storage/loot/LootTable#m_287276_}
 * (getRandomItems(LootParams, long, Consumer)).
 *
 * <p>Covers {@code LootTable.java.patch#3.1}: routing through {@code getRandomItems(LootContext)}
 * so all pools evaluate and collect before invoking the caller's {@code Consumer} (whereas
 * reverted vanilla streams each pool's output directly to the consumer).
 */
public final class Q1395Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1395";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final List<String> order = new ArrayList<>();
        LootItemFunction.Builder tagFunc = () -> new LootItemFunction() {
            @Override
            public LootItemFunctionType getType() {
                return LootItemFunctions.SET_COUNT;
            }

            @Override
            public ItemStack apply(ItemStack stack, LootContext context) {
                order.add("func");
                return stack;
            }
        };

        LootTable table = LootTable.lootTable()
                .withPool(LootPool.lootPool().add(LootItem.lootTableItem(Items.STONE).apply(tagFunc)))
                .withPool(LootPool.lootPool().add(LootItem.lootTableItem(Items.DIRT).apply(tagFunc)))
                .build();

        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(QuestionArena.ORIGIN))
                .withParameter(LootContextParams.TOOL, ItemStack.EMPTY)
                .withParameter(LootContextParams.BLOCK_STATE, Blocks.STONE.defaultBlockState())
                .create(LootContextParamSets.BLOCK);

        table.getRandomItems(params, 1395L, stack -> order.add("consume"));

        JsonArray arr = new JsonArray();
        for (String step : order) {
            arr.add(step);
        }
        JsonObject out = new JsonObject();
        out.add("order", arr);
        ctx.recordReturn("LootTable.getRandomItemsConsumer", out);
    }
}
