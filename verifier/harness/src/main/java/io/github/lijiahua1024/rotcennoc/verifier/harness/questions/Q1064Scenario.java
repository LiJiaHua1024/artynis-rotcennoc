package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1064: {@code net/minecraft/world/item/ItemStack#m_41739_} (save).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#7.1}:
 * writes {@code ForgeCaps} only when {@code serializeCaps()} is non-null and non-empty.
 */
public final class Q1064Scenario implements QuestionScenario {
    private static final ResourceLocation NON_EMPTY_CAP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1064_non_empty_cap_item");
    private static final ResourceLocation EMPTY_CAP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1064_empty_cap_item");

    @Override
    public String questionId() {
        return "Q1064";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item nonEmptyCapItem = getOrRegisterCapItem(NON_EMPTY_CAP_ITEM_ID, true);
        Item emptyCapItem = getOrRegisterCapItem(EMPTY_CAP_ITEM_ID, false);

        // Case 1: non-empty serialized caps -> Forge writes ForgeCaps, reverted vanilla omits it.
        record(ctx, "with_non_empty_caps", new ItemStack(nonEmptyCapItem));

        // Case 2: empty serialized caps -> omits ForgeCaps (cnbt.isEmpty() branch).
        record(ctx, "with_empty_caps", new ItemStack(emptyCapItem));

        // Case 3: no capabilities -> omits ForgeCaps (cnbt == null branch).
        record(ctx, "without_caps", new ItemStack(Items.STICK));
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack stack) {
        // Trigger lazy capability initialization so serializeCaps() reflects attached providers.
        if (!stack.isEmpty()) {
            stack.getCapability(ForgeCapabilities.ITEM_HANDLER);
        }
        CompoundTag saved = stack.save(new CompoundTag());
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasForgeCaps", saved.contains("ForgeCaps"));
        out.add("nbt", NbtJson.toJson(saved));
        ctx.recordReturn("ItemStack.save", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCapItem(ResourceLocation id, boolean nonEmpty) {
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (ForgeRegistries.ITEMS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = nonEmpty
                    ? new Item(new Item.Properties()) {
                        @Override
                        public ICapabilitySerializable<CompoundTag> initCapabilities(ItemStack stack, CompoundTag nbt) {
                            return new ICapabilitySerializable<>() {
                                @Override
                                public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                                    return LazyOptional.empty();
                                }

                                @Override
                                public CompoundTag serializeNBT() {
                                    CompoundTag tag = new CompoundTag();
                                    tag.putInt("k", 7);
                                    return tag;
                                }

                                @Override
                                public void deserializeNBT(CompoundTag tag) {
                                }
                            };
                        }
                    }
                    : new Item(new Item.Properties()) {
                        @Override
                        public ICapabilitySerializable<CompoundTag> initCapabilities(ItemStack stack, CompoundTag nbt) {
                            return new ICapabilitySerializable<>() {
                                @Override
                                public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                                    return LazyOptional.empty();
                                }

                                @Override
                                public CompoundTag serializeNBT() {
                                    return new CompoundTag();
                                }

                                @Override
                                public void deserializeNBT(CompoundTag tag) {
                                }
                            };
                        }
                    };
            itemReg.register(id, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
