package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0481: {@code net/minecraft/network/protocol/game/ServerboundContainerClickPacket#m_5779_}
 * (write).
 *
 * <p>Covers {@code ServerboundContainerClickPacket.java.patch#1.1}: writing {@code carriedItem}
 * with {@code buf.writeItemStack(stack, false)} so the full NBT tag is kept instead of the
 * limited {@code getShareTag()} tag.
 */
public final class Q0481Scenario implements QuestionScenario {
    private static final ResourceLocation STRIP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0481_strip_share_tag_item");

    @Override
    public String questionId() {
        return "Q0481";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item stripItem = getOrRegisterStripItem();
        ItemStack carried = new ItemStack(stripItem);
        carried.getOrCreateTag().putString("secret", "keep_me");

        ServerboundContainerClickPacket pkt = new ServerboundContainerClickPacket(
                1, 0, 0, 0, ClickType.PICKUP, carried, new Int2ObjectOpenHashMap<>());
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            pkt.write(buf);
            ServerboundContainerClickPacket decoded = new ServerboundContainerClickPacket(buf);
            ItemStack decodedItem = decoded.getCarriedItem();
            CompoundTag decodedTag = decodedItem.getTag();

            JsonObject out = new JsonObject();
            out.addProperty("hasTag", decodedTag != null);
            out.addProperty("secret", decodedTag == null ? "" : decodedTag.getString("secret"));
            ctx.recordReturn("ServerboundContainerClickPacket.write", out);
        } finally {
            buf.release();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterStripItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(STRIP_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(STRIP_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public CompoundTag getShareTag(ItemStack stack) {
                    return null;
                }
            };
            itemReg.register(STRIP_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
