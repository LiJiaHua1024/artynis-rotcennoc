package io.github.lijiahua1024.rotcennoc.modloadingtest;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.RegisterCapabilitiesEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

@Mod(ModLoadingTestMod.MOD_ID)
public final class ModLoadingTestMod {
    public static final String MOD_ID = "rotcennoc_modloading_test";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);

    public static final RegistryObject<Block> PROBE_BLOCK = BLOCKS.register("probe_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.STONE)));
    public static final RegistryObject<Item> PROBE_BLOCK_ITEM = ITEMS.register("probe_block",
            () -> new BlockItem(PROBE_BLOCK.get(), new Item.Properties()));

    private int serverTicks = 0;
    private boolean serverProbeExecuted = false;

    public ModLoadingTestMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);

        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ModLoadingTestConfig.COMMON_SPEC);
        modBus.addListener(this::onConfigLoad);
        modBus.addListener(this::onCommonSetup);
        modBus.addListener(this::onRegisterCapabilities);

        ModLoadingTestNetwork.init();

        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private void onConfigLoad(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == ModLoadingTestConfig.COMMON_SPEC) {
            ModLoadingProbeRecorder.markConfigLoaded();
        }
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        ModLoadingProbeRecorder.markCommonSetup();
    }

    private void onRegisterCapabilities(RegisterCapabilitiesEvent event) {
        event.register(ModLoadingTestCapability.IProbeCap.class);
        ModLoadingProbeRecorder.markRegisterCapabilities();
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || serverProbeExecuted) return;
        String outProp = System.getProperty("artynis.modloading.out", "");
        if (outProp.isBlank()) return;

        serverTicks++;
        if (serverTicks < 5) return;
        serverProbeExecuted = true;

        try {
            ModLoadingProbeRecorder.runServerProbesAndWrite(
                    event.getServer(), event.getServer().overworld(), Path.of(outProp));
            LOGGER.info("Wrote ModLoadingTestMod server probe record -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("ModLoadingTestMod server probe failed", t);
        } finally {
            event.getServer().halt(false);
        }
    }
}
