package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Q0477: {@code net/minecraft/network/FriendlyByteBuf#readItem}.
 *
 * <p>Covers {@code FriendlyByteBuf.java.patch#4.1}: calling {@code itemstack.readShareTag(readNbt())}
 * instead of {@code itemstack.setTag(readNbt())}.
 */
public final class Q0477Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0477";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            CompoundTag payload = new CompoundTag();
            payload.putString("foo", "bar");
            currentCase[0] = "share_tag_with_nbt";
            readWireItem(ctx, currentCase[0], TestMod.TEST_SHARE_TAG_ITEM.get(), 1, payload);

            currentCase[0] = "share_tag_null_nbt";
            readWireItem(ctx, currentCase[0], TestMod.TEST_SHARE_TAG_ITEM.get(), 1, null);

            currentCase[0] = "empty_item";
            FriendlyByteBuf emptyBuf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                emptyBuf.writeBoolean(false);
                ItemStack emptyRead = emptyBuf.readItem();
                JsonObject out = new JsonObject();
                out.addProperty("case", currentCase[0]);
                out.add("stack", NbtJson.itemStack(emptyRead));
                ctx.recordReturn("FriendlyByteBuf.readItem", out);
            } finally {
                emptyBuf.release();
            }
        }
    }

    private static void readWireItem(ScenarioContext ctx, String caseName, Item item, int count, CompoundTag tag) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeBoolean(true);
            buf.writeId(BuiltInRegistries.ITEM, item);
            buf.writeByte(count);
            buf.writeNbt(tag);
            ItemStack read = buf.readItem();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.add("stack", NbtJson.itemStack(read));
            out.addProperty("hasMarker", read.hasTag() && read.getTag().getBoolean("read_share_applied"));
            ctx.recordReturn("FriendlyByteBuf.readItem", out);
        } finally {
            buf.release();
        }
    }
}
