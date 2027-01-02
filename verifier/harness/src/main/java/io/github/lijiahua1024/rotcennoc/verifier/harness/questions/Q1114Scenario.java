package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1114: {@code net/minecraft/world/item/crafting/RepairItemRecipe#m_5874_} (assemble).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#2.1: early return in loop on {@code !itemstack1.isRepairable()}</li>
 *   <li>#3.1: {@code itemstack3.isRepairable()} in post-loop check</li>
 *   <li>#3.2: stack-sensitive {@code itemstack3.getMaxDamage()} instead of {@code item.getMaxDamage()}</li>
 * </ul>
 */
public final class Q1114Scenario implements QuestionScenario {
    private static final ResourceLocation RECIPE_ID = new ResourceLocation(TestMod.MOD_ID, "q1114_repair");
    private static final ResourceLocation STACK_DAMAGE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1114_stack_damage_item");
    private static final ResourceLocation TOGGLE_REPAIR_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1114_toggle_repair_item");

    @Override
    public String questionId() {
        return "Q1114";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item stackDamageItem = getOrRegisterStackDamageItem();
        Item toggleRepairItem = getOrRegisterToggleRepairItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1114Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        RepairItemRecipe recipe = new RepairItemRecipe(RECIPE_ID, CraftingBookCategory.MISC);

        // Case A (#2.1): unrepairable from the start; Forge exits at slot 1 before slot 2 is read.
        final boolean[] slot2Read = new boolean[]{false};
        CraftingContainer containerA = new TransientCraftingContainer(new CraftingMenu(1, player.getInventory()), 2, 2) {
            @Override
            public ItemStack getItem(int slot) {
                if (slot == 2) {
                    slot2Read[0] = true;
                }
                return super.getItem(slot);
            }
        };
        ItemStack unrep0 = new ItemStack(toggleRepairItem);
        unrep0.getOrCreateTag().putBoolean("unrep", true);
        ItemStack unrep1 = new ItemStack(toggleRepairItem);
        unrep1.getOrCreateTag().putBoolean("unrep", true);
        containerA.setItem(0, unrep0);
        containerA.setItem(1, unrep1);
        containerA.setItem(2, new ItemStack(Items.APPLE));
        ItemStack outA = recipe.assemble(containerA, level.registryAccess());
        JsonObject resA = new JsonObject();
        resA.addProperty("case", "early_exit_unrepairable");
        resA.addProperty("empty", outA.isEmpty());
        resA.addProperty("slot2Read", slot2Read[0]);
        ctx.recordReturn("RepairItemRecipe.assemble", resA);

        // Case B (#3.1): repairable during loop (#2.1 passes), flipped to unrepairable when slot 2 is read.
        ItemStack flip0 = new ItemStack(toggleRepairItem);
        ItemStack flip1 = new ItemStack(toggleRepairItem);
        CraftingContainer containerB = new TransientCraftingContainer(new CraftingMenu(2, player.getInventory()), 2, 2) {
            @Override
            public ItemStack getItem(int slot) {
                if (slot == 2) {
                    flip0.getOrCreateTag().putBoolean("unrep", true);
                }
                return super.getItem(slot);
            }
        };
        containerB.setItem(0, flip0);
        containerB.setItem(1, flip1);
        ItemStack outB = recipe.assemble(containerB, level.registryAccess());
        JsonObject resB = new JsonObject();
        resB.addProperty("case", "post_loop_unrepairable");
        resB.addProperty("empty", outB.isEmpty());
        ctx.recordReturn("RepairItemRecipe.assemble", resB);

        // Case C (#3.2): stack-sensitive getMaxDamage() == 200 vs Item default 100.
        CraftingContainer containerC = new TransientCraftingContainer(new CraftingMenu(3, player.getInventory()), 2, 2);
        ItemStack dmg0 = new ItemStack(stackDamageItem);
        dmg0.setDamageValue(120);
        ItemStack dmg1 = new ItemStack(stackDamageItem);
        dmg1.setDamageValue(120);
        containerC.setItem(0, dmg0);
        containerC.setItem(1, dmg1);
        ItemStack outC = recipe.assemble(containerC, level.registryAccess());
        JsonObject resC = new JsonObject();
        resC.addProperty("case", "stack_sensitive_max_damage");
        resC.addProperty("empty", outC.isEmpty());
        resC.addProperty("damageValue", outC.getDamageValue());
        ctx.recordReturn("RepairItemRecipe.assemble", resC);

        // Case D: mismatched items in loop (covers IF_ACMPNE line 50 taken branch).
        CraftingContainer containerD = new TransientCraftingContainer(new CraftingMenu(4, player.getInventory()), 2, 2);
        containerD.setItem(0, new ItemStack(Items.IRON_SWORD));
        containerD.setItem(1, new ItemStack(Items.WOODEN_SWORD));
        ItemStack outD = recipe.assemble(containerD, level.registryAccess());
        JsonObject resD = new JsonObject();
        resD.addProperty("case", "mismatched_items");
        resD.addProperty("empty", outD.isEmpty());
        ctx.recordReturn("RepairItemRecipe.assemble", resD);

        // Case E: slot 0 emptied when slot 2 is read so post-loop getItem() returns AIR != slot 1 item
        // (covers IF_ACMPNE line 60 taken branch).
        ItemStack shrink0 = new ItemStack(toggleRepairItem);
        ItemStack shrink1 = new ItemStack(toggleRepairItem);
        CraftingContainer containerE = new TransientCraftingContainer(new CraftingMenu(5, player.getInventory()), 2, 2) {
            @Override
            public ItemStack getItem(int slot) {
                if (slot == 2) {
                    shrink0.setCount(0);
                }
                return super.getItem(slot);
            }
        };
        containerE.setItem(0, shrink0);
        containerE.setItem(1, shrink1);
        ItemStack outE = recipe.assemble(containerE, level.registryAccess());
        JsonObject resE = new JsonObject();
        resE.addProperty("case", "post_loop_item_cleared");
        resE.addProperty("empty", outE.isEmpty());
        ctx.recordReturn("RepairItemRecipe.assemble", resE);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterStackDamageItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(STACK_DAMAGE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(STACK_DAMAGE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(100)) {
                @Override
                public int getMaxDamage(ItemStack stack) {
                    return 200;
                }
            };
            itemReg.register(STACK_DAMAGE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterToggleRepairItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(TOGGLE_REPAIR_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(TOGGLE_REPAIR_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(100)) {
                @Override
                public boolean isRepairable(ItemStack stack) {
                    return !(stack.hasTag() && stack.getTag().getBoolean("unrep"));
                }
            };
            itemReg.register(TOGGLE_REPAIR_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
