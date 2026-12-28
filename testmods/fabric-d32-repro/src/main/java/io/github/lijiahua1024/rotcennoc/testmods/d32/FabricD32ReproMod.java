package io.github.lijiahua1024.rotcennoc.testmods.d32;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.advancements.Advancement;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.storage.loot.LootTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test mod (D15) reproducing D32 server-side data loading:
 * - Fabric recipe with Forge-only condition type (must load as in pure Fabric)
 * - Fabric recipe with Fabric custom ingredient ("fabric:type": "fabric:any")
 * - Fabric advancement with Forge-only condition type (must load as in pure Fabric)
 * - Fabric loot table with false "fabric:load_conditions" (must be skipped cleanly)
 * - Also observes Forge mod & world datapack positive controls when present.
 */
public final class FabricD32ReproMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_d32_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d32-repro");
    private static final String SERVER_OUT = System.getProperty("artynis.d32.server.out", "");
    private static final boolean HALT_AFTER_CHECK = Boolean.parseBoolean(System.getProperty("artynis.d32.server.halt", "true"));

    public static Block D32_BLOCK;
    public static Block D32_RP_OVERRIDE_BLOCK;

    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    @Override
    public void onInitialize() {
        D32_BLOCK = registerBlock("d32_block");
        D32_RP_OVERRIDE_BLOCK = registerBlock("d32_rp_override_block");
        LOGGER.info("[D32-REPRO] Registered blocks {} and {}", D32_BLOCK, D32_RP_OVERRIDE_BLOCK);

        if (!SERVER_OUT.isBlank()) {
            ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        }
    }

    private static Block registerBlock(String path) {
        ResourceLocation id = new ResourceLocation(MOD_ID, path);
        Block block = Registry.register(BuiltInRegistries.BLOCK, id, new Block(BlockBehaviour.Properties.of()));
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new Item.Properties()));
        return block;
    }

    private void onServerStarted(MinecraftServer server) {
        if (!REPORT_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            Optional<? extends Recipe<?>> fabricCondRecipe =
                    server.getRecipeManager().byKey(new ResourceLocation(MOD_ID, "d32_conditioned_recipe"));
            Optional<? extends Recipe<?>> fabricIngRecipe =
                    server.getRecipeManager().byKey(new ResourceLocation(MOD_ID, "d32_fabric_ingredient_recipe"));
            boolean fabricIngMatchesOak = false;
            boolean fabricIngMatchesSpruce = false;
            boolean fabricIngRejectsBirch = false;
            if (fabricIngRecipe.isPresent()) {
                @SuppressWarnings("unchecked")
                Recipe<CraftingContainer> cr = (Recipe<CraftingContainer>) fabricIngRecipe.get();
                fabricIngMatchesOak = cr.matches(singleItemGrid(new ItemStack(Items.OAK_PLANKS)), server.overworld());
                fabricIngMatchesSpruce = cr.matches(singleItemGrid(new ItemStack(Items.SPRUCE_PLANKS)), server.overworld());
                fabricIngRejectsBirch = !cr.matches(singleItemGrid(new ItemStack(Items.BIRCH_PLANKS)), server.overworld());
            }

            Advancement fabricCondAdv =
                    server.getAdvancements().getAdvancement(new ResourceLocation(MOD_ID, "d32_conditioned_advancement"));

            LootTable absentModLoot = server.getLootData().getLootTable(
                    new ResourceLocation(MOD_ID, "blocks/d32_absent_mod_compat"));
            boolean fabricLootSkipped = (absentModLoot == LootTable.EMPTY);

            // Forge mod positive control (present when test-d32-forge-control jar is loaded)
            boolean forgeRecipeTrueLoaded = server.getRecipeManager()
                    .byKey(new ResourceLocation("artynis_d32_forge_control", "forge_cond_true")).isPresent();
            boolean forgeRecipeFalseLoaded = server.getRecipeManager()
                    .byKey(new ResourceLocation("artynis_d32_forge_control", "forge_cond_false")).isPresent();
            boolean forgeAdvTrueLoaded = server.getAdvancements()
                    .getAdvancement(new ResourceLocation("artynis_d32_forge_control", "forge_cond_true")) != null;
            boolean forgeAdvFalseLoaded = server.getAdvancements()
                    .getAdvancement(new ResourceLocation("artynis_d32_forge_control", "forge_cond_false")) != null;

            // World datapack / vanilla-pack positive control
            boolean datapackRecipeTrueLoaded = server.getRecipeManager()
                    .byKey(new ResourceLocation("minecraft", "d32_datapack_forge_true")).isPresent();
            boolean datapackRecipeFalseLoaded = server.getRecipeManager()
                    .byKey(new ResourceLocation("minecraft", "d32_datapack_forge_false")).isPresent();
            boolean datapackAdvTrueLoaded = server.getAdvancements()
                    .getAdvancement(new ResourceLocation("minecraft", "d32_datapack_forge_true")) != null;
            boolean datapackAdvFalseLoaded = server.getAdvancements()
                    .getAdvancement(new ResourceLocation("minecraft", "d32_datapack_forge_false")) != null;

            boolean fabricSideOk = fabricCondRecipe.isPresent()
                    && fabricIngRecipe.isPresent()
                    && fabricIngMatchesOak
                    && fabricIngMatchesSpruce
                    && fabricIngRejectsBirch
                    && (fabricCondAdv != null)
                    && fabricLootSkipped;

            String json = "{\n"
                    + "  \"fabric_side_ok\": " + fabricSideOk + ",\n"
                    + "  \"fabric_conditioned_recipe_loaded\": " + fabricCondRecipe.isPresent() + ",\n"
                    + "  \"fabric_custom_ingredient_recipe_loaded\": " + fabricIngRecipe.isPresent() + ",\n"
                    + "  \"fabric_custom_ingredient_matches_oak\": " + fabricIngMatchesOak + ",\n"
                    + "  \"fabric_custom_ingredient_matches_spruce\": " + fabricIngMatchesSpruce + ",\n"
                    + "  \"fabric_custom_ingredient_rejects_birch\": " + fabricIngRejectsBirch + ",\n"
                    + "  \"fabric_conditioned_advancement_loaded\": " + (fabricCondAdv != null) + ",\n"
                    + "  \"fabric_loot_condition_skipped\": " + fabricLootSkipped + ",\n"
                    + "  \"forge_recipe_true_loaded\": " + forgeRecipeTrueLoaded + ",\n"
                    + "  \"forge_recipe_false_loaded\": " + forgeRecipeFalseLoaded + ",\n"
                    + "  \"forge_advancement_true_loaded\": " + forgeAdvTrueLoaded + ",\n"
                    + "  \"forge_advancement_false_loaded\": " + forgeAdvFalseLoaded + ",\n"
                    + "  \"datapack_recipe_true_loaded\": " + datapackRecipeTrueLoaded + ",\n"
                    + "  \"datapack_recipe_false_loaded\": " + datapackRecipeFalseLoaded + ",\n"
                    + "  \"datapack_advancement_true_loaded\": " + datapackAdvTrueLoaded + ",\n"
                    + "  \"datapack_advancement_false_loaded\": " + datapackAdvFalseLoaded + "\n"
                    + "}\n";

            Path outPath = Path.of(SERVER_OUT);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, json, StandardCharsets.UTF_8);
            LOGGER.info("[D32-REPRO] Wrote server report (fabric_side_ok={}) to {}", fabricSideOk, outPath);
        } catch (IOException e) {
            LOGGER.error("[D32-REPRO] Failed writing server report", e);
        } finally {
            if (HALT_AFTER_CHECK) {
                server.halt(false);
            }
        }
    }

    private static CraftingContainer singleItemGrid(ItemStack stack) {
        AbstractContainerMenu dummy = new AbstractContainerMenu(null, 0) {
            @Override
            public ItemStack quickMoveStack(Player player, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
        TransientCraftingContainer grid = new TransientCraftingContainer(dummy, 3, 3);
        grid.setItem(0, stack);
        return grid;
    }
}
