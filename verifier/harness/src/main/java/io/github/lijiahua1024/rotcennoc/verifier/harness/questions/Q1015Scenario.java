package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;

/**
 * Q1015: {@code net/minecraft/world/item/BlockItem#registerBlocks} (patch hunk {@code #3.2}).
 *
 * <p>Hunk {@code BlockItem.java.patch#3.2} adds {@code removeFromBlockToItemMap(Map, Item)}
 * immediately after {@code registerBlocks(Map, Item)}.
 */
public final class Q1015Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1015";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockItem stoneItem = (BlockItem) Items.STONE;
        Map<Block, Item> map = new HashMap<>();

        // Exercise registerBlocks first to cover the target method listed in questions.json.
        stoneItem.registerBlocks(map, Items.STONE);
        JsonObject regOut = new JsonObject();
        regOut.addProperty("case", "register_stone");
        regOut.addProperty("containsStone", map.containsKey(Blocks.STONE));
        regOut.addProperty("sameItem", map.get(Blocks.STONE) == Items.STONE);
        regOut.addProperty("size", map.size());
        ctx.recordReturn("BlockItem.registerBlocks", regOut);

        // Case 1: Remove matching mapping via Forge-added removeFromBlockToItemMap.
        recordRemove(ctx, "remove_matching", stoneItem, map, Items.STONE);

        // Case 2: Remove mapping even when itemIn differs from mapped value.
        map.put(Blocks.STONE, Items.DIRT);
        map.put(Blocks.DIRT, Items.DIRT);
        recordRemove(ctx, "remove_ignores_item_arg", stoneItem, map, Items.STONE);

        JsonObject finalOut = new JsonObject();
        finalOut.addProperty("case", "final_map_state");
        finalOut.addProperty("containsStone", map.containsKey(Blocks.STONE));
        finalOut.addProperty("containsDirt", map.containsKey(Blocks.DIRT));
        finalOut.addProperty("size", map.size());
        ctx.recordReturn("BlockItem.registerBlocks", finalOut);
    }

    private static void recordRemove(ScenarioContext ctx, String caseName, BlockItem blockItem,
                                     Map<Block, Item> map, Item itemArg) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        int sizeBefore = map.size();
        try {
            blockItem.removeFromBlockToItemMap(map, itemArg);
            out.addProperty("threw", false);
            out.addProperty("sizeBefore", sizeBefore);
            out.addProperty("sizeAfter", map.size());
            out.addProperty("containsStoneAfter", map.containsKey(Blocks.STONE));
        } catch (RuntimeException | LinkageError e) {
            out.addProperty("threw", true);
            out.addProperty("error", e.getClass().getName());
        }
        ctx.recordReturn("BlockItem.removeFromBlockToItemMap", out);
    }
}
