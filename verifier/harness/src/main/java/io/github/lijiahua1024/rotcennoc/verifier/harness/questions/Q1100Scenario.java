package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.FireworkStarRecipe;

/**
 * Q1100: {@code net/minecraft/world/item/crafting/FireworkStarRecipe#m_5874_} (assemble).
 *
 * <p>Covers {@code FireworkStarRecipe.java.patch#1.1}: calling {@code shape.save(compoundtag)},
 * which writes {@code "forge:shape_type"} alongside {@code "Type"}.
 */
public final class Q1100Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1100";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        AbstractContainerMenu dummyMenu = new AbstractContainerMenu(null, -1) {
            @Override
            public ItemStack quickMoveStack(Player player, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return false;
            }
        };
        CraftingContainer container = new TransientCraftingContainer(dummyMenu, 2, 2);
        container.setItem(0, new ItemStack(Items.GUNPOWDER));
        container.setItem(1, new ItemStack(Items.RED_DYE));

        FireworkStarRecipe recipe = new FireworkStarRecipe(
                new ResourceLocation(TestMod.MOD_ID, "q1100_star"), CraftingBookCategory.MISC);
        ItemStack result = recipe.assemble(container, server.registryAccess());
        CompoundTag explosion = result.getOrCreateTagElement("Explosion");

        JsonObject out = new JsonObject();
        out.addProperty("hasForgeShapeType", explosion.contains("forge:shape_type"));
        out.addProperty("forgeShapeType", explosion.getString("forge:shape_type"));
        out.addProperty("typeByte", explosion.getByte("Type"));
        out.add("explosionNbt", NbtJson.toJson(explosion));
        ctx.recordReturn("FireworkStarRecipe.assemble", out);
    }
}
