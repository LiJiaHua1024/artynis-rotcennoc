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
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0989: {@code net/minecraft/world/inventory/AbstractFurnaceMenu#m_38988_} (isFuel).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/AbstractFurnaceMenu.java.patch#1.1}:
 * {@code return ForgeHooks.getBurnTime(stack, this.recipeType) > 0;}.
 */
public final class Q0989Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FUEL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0989_custom_fuel");

    private static final class ExposedFurnaceMenu extends FurnaceMenu {
        ExposedFurnaceMenu(Inventory inv) {
            super(0, inv);
        }

        boolean callIsFuel(ItemStack stack) {
            return super.isFuel(stack);
        }
    }

    @Override
    public String questionId() {
        return "Q0989";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFuel = getOrRegisterCustomFuel();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0989Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ExposedFurnaceMenu menu = new ExposedFurnaceMenu(player.getInventory());

        record(ctx, "custom_fuel", menu.callIsFuel(new ItemStack(customFuel)));
        record(ctx, "coal", menu.callIsFuel(new ItemStack(Items.COAL)));
        record(ctx, "stone", menu.callIsFuel(new ItemStack(Items.STONE)));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean isFuel) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isFuel", isFuel);
        ctx.recordReturn("AbstractFurnaceMenu.isFuel", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomFuel() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_FUEL_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_FUEL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getBurnTime(ItemStack itemStack, RecipeType<?> recipeType) {
                    return recipeType == RecipeType.SMELTING ? 200 : 0;
                }
            };
            itemReg.register(CUSTOM_FUEL_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
