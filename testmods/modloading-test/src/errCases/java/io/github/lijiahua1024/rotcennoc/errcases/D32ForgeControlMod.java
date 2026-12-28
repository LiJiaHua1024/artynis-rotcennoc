package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Minimal Forge positive-control mod for D32: verifies Forge mod recipes/advancements with
 * Forge ICondition ("forge:true" / "forge:false") and block models with Forge "loader": "forge:empty"
 * continue to be evaluated by Forge after D32 is implemented.
 */
@Mod(D32ForgeControlMod.MOD_ID)
public class D32ForgeControlMod {
    public static final String MOD_ID = "artynis_d32_forge_control";

    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);

    public static final RegistryObject<Block> FORGE_EMPTY_BLOCK =
            BLOCKS.register("forge_empty_block", () -> new Block(BlockBehaviour.Properties.of()));
    public static final RegistryObject<Item> FORGE_EMPTY_BLOCK_ITEM =
            ITEMS.register("forge_empty_block", () -> new BlockItem(FORGE_EMPTY_BLOCK.get(), new Item.Properties()));

    public D32ForgeControlMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
    }
}
