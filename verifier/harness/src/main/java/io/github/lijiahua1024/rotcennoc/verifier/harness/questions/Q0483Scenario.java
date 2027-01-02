package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0483: {@code net/minecraft/network/protocol/game/ServerboundSetCreativeModeSlotPacket#m_5779_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/network/protocol/game/ServerboundSetCreativeModeSlotPacket.java.patch#1.1}:
 * calling {@code writeItemStack(stack, false)} (full tag) instead of {@code writeItem(stack)} (share tag).
 */
public final class Q0483Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0483_stripped_share_tag_item");

    @Override
    public String questionId() {
        return "Q0483";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ItemStack stack = new ItemStack(customItem);
        stack.getOrCreateTag().putString("secret", "full_value");
        stack.getOrCreateTag().putString("visible", "shown");

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ServerboundSetCreativeModeSlotPacket packet = new ServerboundSetCreativeModeSlotPacket(3, stack);
            packet.write(buf);

            int slot = buf.readShort();
            ItemStack decoded = buf.readItem();
            CompoundTag tag = decoded.getTag();

            JsonObject out = new JsonObject();
            out.addProperty("slot", slot);
            out.addProperty("hasSecret", tag != null && tag.contains("secret"));
            out.addProperty("secret", tag != null ? tag.getString("secret") : "");
            out.addProperty("visible", tag != null ? tag.getString("visible") : "");
            ctx.recordReturn("ServerboundSetCreativeModeSlotPacket.write", out);
        } finally {
            buf.release();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties()) {
                @Override
                public CompoundTag getShareTag(ItemStack stack) {
                    CompoundTag share = new CompoundTag();
                    share.putString("visible", "shown");
                    return share;
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
