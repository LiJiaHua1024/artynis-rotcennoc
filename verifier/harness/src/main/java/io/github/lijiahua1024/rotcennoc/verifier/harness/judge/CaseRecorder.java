package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Records entries tagged with the case index, plus small helpers shared by the executors. */
final class CaseRecorder {
    final ScenarioContext ctx;
    private int index;

    CaseRecorder(ScenarioContext ctx) {
        this.ctx = ctx;
    }

    void begin(int caseIndex) {
        this.index = caseIndex;
    }

    void event(String name, JsonObject data) {
        data.addProperty("case", index);
        ctx.recordEvent(name, data);
    }

    void result(String name, JsonObject data) {
        data.addProperty("case", index);
        ctx.recordReturn(name, data);
    }

    void blockNbt(String name, JsonObject data) {
        data.addProperty("case", index);
        ctx.recordBlockNbt(name, data);
    }

    void entityNbt(String name, JsonObject data) {
        data.addProperty("case", index);
        ctx.recordEntityNbt(name, data);
    }

    /**
     * Runs the code under test. Exceptions are part of the behaviour, so they are recorded and compared.
     * Messages are kept only for plain JDK exceptions thrown by name; others contain runtime class names,
     * which differ between Forge (official names) and Fabric (intermediary names).
     */
    static String outcome(Runnable action) {
        try {
            action.run();
            return "ok";
        } catch (RuntimeException | LinkageError | AssertionError e) {
            String type = e.getClass().getName();
            if (type.equals("java.lang.RuntimeException") || type.equals("java.lang.IllegalStateException")
                    || type.equals("java.lang.IllegalArgumentException")) {
                return type + ": " + e.getMessage();
            }
            return type.startsWith("java.") ? type : "subclass of " + e.getClass().getSuperclass().getName();
        }
    }

    static BlockPos pos(JsonElement element) {
        JsonArray a = element.getAsJsonArray();
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    static Item item(JsonElement id) {
        Item item = BuiltInRegistries.ITEM.get(new ResourceLocation(id.getAsString()));
        if (item == Items.AIR && !id.getAsString().equals("minecraft:air")) {
            throw new IllegalArgumentException("Generator used an unknown item: " + id.getAsString());
        }
        return item;
    }

    static Block block(JsonElement id) {
        Block block = BuiltInRegistries.BLOCK.get(new ResourceLocation(id.getAsString()));
        if (block == Blocks.AIR && !id.getAsString().equals("minecraft:air")) {
            throw new IllegalArgumentException("Generator used an unknown block: " + id.getAsString());
        }
        return block;
    }

    static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    static String id(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }
}
