package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/** ItemStack#isCorrectToolForDrops (m_41735_) over random tools, NBT flags and block states. */
final class ItemStackToolCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    ItemStackToolCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        ItemStack stack = new ItemStack(CaseRecorder.item(c.get("item")));
        CompoundTag tag = stack.getOrCreateTag();
        tag.putString(c.get("markerKey").getAsString(), c.get("marker").getAsString());
        if (c.get("obsidianOk").getAsBoolean()) {
            tag.putBoolean("obsidian_ok", true);
        }
        if (c.get("boost").getAsBoolean()) {
            tag.putBoolean("boost", true);
        }
        BlockState state = CaseRecorder.block(c.get("block")).defaultBlockState();
        JsonObject out = new JsonObject();
        boolean[] result = new boolean[1];
        out.addProperty("outcome", CaseRecorder.outcome(() -> result[0] = stack.isCorrectToolForDrops(state)));
        out.addProperty("result", result[0]);
        out.addProperty("block", c.get("block").getAsString());
        out.add("stack", NbtJson.itemStack(stack));
        rec.result("ItemStack.isCorrectToolForDrops", out);
    }
}
