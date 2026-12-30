package io.github.lijiahua1024.rotcennoc.testmod;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.SoundAction;
import net.minecraftforge.common.SoundActions;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.capabilities.RegisterCapabilitiesEvent;
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.RegisterStructureConversionsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.ForgeFlowingFluid;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod(TestMod.MOD_ID)
public final class TestMod {
    public static final String MOD_ID = "rotcennoc_testmod";
    public static final ResourceLocation BLOCK_ENTITY_CAP_KEY = new ResourceLocation(MOD_ID, "counter");

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);
    public static final DeferredRegister<FluidType> FLUID_TYPES =
            DeferredRegister.create(ForgeRegistries.Keys.FLUID_TYPES, MOD_ID);
    public static final DeferredRegister<Fluid> FLUIDS =
            DeferredRegister.create(ForgeRegistries.FLUIDS, MOD_ID);

    public static final RegistryObject<TestBreakBlock> TEST_BREAK_BLOCK = BLOCKS.register("test_break_block",
            () -> new TestBreakBlock(BlockBehaviour.Properties.copy(Blocks.STONE).requiresCorrectToolForDrops()));
    public static final RegistryObject<TestExplodeBlock> TEST_EXPLODE_BLOCK = BLOCKS.register("test_explode_block",
            () -> new TestExplodeBlock(BlockBehaviour.Properties.copy(Blocks.STONE)));
    public static final RegistryObject<TestEntityBlock> TEST_ENTITY_BLOCK = BLOCKS.register("test_entity_block",
            () -> new TestEntityBlock(BlockBehaviour.Properties.copy(Blocks.STONE)));
    public static final RegistryObject<TestItemHandlerBlock> TEST_ITEM_HANDLER_BLOCK = BLOCKS.register("test_item_handler_block",
            () -> new TestItemHandlerBlock(BlockBehaviour.Properties.copy(Blocks.STONE)));
    public static final RegistryObject<TestBedBlock> TEST_BED_BLOCK = BLOCKS.register("test_bed_block",
            () -> new TestBedBlock(BlockBehaviour.Properties.copy(Blocks.WHITE_WOOL)));

    public static final RegistryObject<Item> TEST_BREAK_BLOCK_ITEM = ITEMS.register("test_break_block",
            () -> new BlockItem(TEST_BREAK_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEST_EXPLODE_BLOCK_ITEM = ITEMS.register("test_explode_block",
            () -> new BlockItem(TEST_EXPLODE_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEST_ENTITY_BLOCK_ITEM = ITEMS.register("test_entity_block",
            () -> new BlockItem(TEST_ENTITY_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEST_ITEM_HANDLER_BLOCK_ITEM = ITEMS.register("test_item_handler_block",
            () -> new BlockItem(TEST_ITEM_HANDLER_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEST_BED_BLOCK_ITEM = ITEMS.register("test_bed_block",
            () -> new BlockItem(TEST_BED_BLOCK.get(), new Item.Properties()));

    public static final RegistryObject<TestBreakToolItem> TEST_BREAK_TOOL = ITEMS.register("test_break_tool",
            () -> new TestBreakToolItem(new Item.Properties().durability(10)));
    public static final RegistryObject<TestCapItem> TEST_CAP_ITEM = ITEMS.register("test_cap_item",
            () -> new TestCapItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<TestNoBookItem> TEST_NO_BOOK_SWORD = ITEMS.register("test_no_book_sword",
            () -> new TestNoBookItem(new Item.Properties()));
    public static final RegistryObject<TestShareTagItem> TEST_SHARE_TAG_ITEM = ITEMS.register("test_share_tag_item",
            () -> new TestShareTagItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<TestFuelRemainderItem> TEST_FUEL_REMAINDER_ITEM = ITEMS.register("test_fuel_remainder_item",
            () -> new TestFuelRemainderItem(new Item.Properties()));
    public static final RegistryObject<TestAttrToolItem> TEST_ATTR_TOOL = ITEMS.register("test_attr_tool",
            () -> new TestAttrToolItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<BowItem> TEST_BOW = ITEMS.register("test_bow",
            () -> new BowItem(new Item.Properties()));

    public static final RegistryObject<FluidType> TEST_CUSTOM_FLUID_TYPE = FLUID_TYPES.register("test_custom_fluid",
            () -> new FluidType(FluidType.Properties.create()
                    .sound(SoundActions.BUCKET_EMPTY, SoundEvents.BELL_BLOCK)));
    public static final RegistryObject<FlowingFluid> TEST_CUSTOM_FLUID = FLUIDS.register("test_custom_fluid",
            () -> new ForgeFlowingFluid.Source(testFluidProps()));
    public static final RegistryObject<FlowingFluid> TEST_CUSTOM_FLUID_FLOWING = FLUIDS.register("test_custom_fluid_flowing",
            () -> new ForgeFlowingFluid.Flowing(testFluidProps()));
    public static final RegistryObject<TestCustomBucketItem> TEST_CUSTOM_BUCKET = ITEMS.register("test_custom_bucket",
            () -> new TestCustomBucketItem(TEST_CUSTOM_FLUID, new Item.Properties().stacksTo(1)));

    public static final RegistryObject<FluidType> TEST_T27_LAVA_FLUID_TYPE = FLUID_TYPES.register("test_t27_lava_fluid",
            () -> new FluidType(FluidType.Properties.create()) {
                @Override
                public SoundEvent getSound(SoundAction action) {
                    return null;
                }
            });
    public static final RegistryObject<FlowingFluid> TEST_T27_LAVA_FLUID = FLUIDS.register("test_t27_lava_fluid",
            () -> new ForgeFlowingFluid.Source(t27LavaFluidProps()));
    public static final RegistryObject<FlowingFluid> TEST_T27_LAVA_FLUID_FLOWING = FLUIDS.register("test_t27_lava_fluid_flowing",
            () -> new ForgeFlowingFluid.Flowing(t27LavaFluidProps()));
    public static final RegistryObject<TestCustomBucketItem> TEST_T27_LAVA_BUCKET = ITEMS.register("test_t27_lava_bucket",
            () -> new TestCustomBucketItem(TEST_T27_LAVA_FLUID, new Item.Properties().stacksTo(1)));

    public static final RegistryObject<FluidType> TEST_EXTINGUISH_FLUID_TYPE = FLUID_TYPES.register("test_extinguish_fluid",
            () -> new FluidType(FluidType.Properties.create().canExtinguish(true)) {
                @Override
                public boolean isVanilla() {
                    return true;
                }

                @Override
                public boolean canExtinguish(Entity entity) {
                    return true;
                }
            });
    public static final RegistryObject<FlowingFluid> TEST_EXTINGUISH_FLUID = FLUIDS.register("test_extinguish_fluid",
            () -> new ForgeFlowingFluid.Source(extinguishFluidProps()));
    public static final RegistryObject<FlowingFluid> TEST_EXTINGUISH_FLUID_FLOWING = FLUIDS.register("test_extinguish_fluid_flowing",
            () -> new ForgeFlowingFluid.Flowing(extinguishFluidProps()));
    public static final RegistryObject<LiquidBlock> TEST_EXTINGUISH_FLUID_BLOCK = BLOCKS.register("test_extinguish_fluid",
            () -> new LiquidBlock(TEST_EXTINGUISH_FLUID, BlockBehaviour.Properties.copy(Blocks.WATER).noLootTable()));

    public static final RegistryObject<Item> TEST_T27_EMPTY_INPUT = ITEMS.register("test_t27_empty_input",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> TEST_T27_STACK_INPUT = ITEMS.register("test_t27_stack_input",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<TestStackSizeItem> TEST_T27_STACK_ITEM = ITEMS.register("test_t27_stack_item",
            () -> new TestStackSizeItem(new Item.Properties().stacksTo(32)));

    private static ForgeFlowingFluid.Properties testFluidProps() {
        return new ForgeFlowingFluid.Properties(TEST_CUSTOM_FLUID_TYPE, TEST_CUSTOM_FLUID, TEST_CUSTOM_FLUID_FLOWING)
                .bucket(TEST_CUSTOM_BUCKET);
    }

    private static ForgeFlowingFluid.Properties t27LavaFluidProps() {
        return new ForgeFlowingFluid.Properties(TEST_T27_LAVA_FLUID_TYPE, TEST_T27_LAVA_FLUID, TEST_T27_LAVA_FLUID_FLOWING)
                .bucket(TEST_T27_LAVA_BUCKET);
    }

    private static ForgeFlowingFluid.Properties extinguishFluidProps() {
        return new ForgeFlowingFluid.Properties(TEST_EXTINGUISH_FLUID_TYPE, TEST_EXTINGUISH_FLUID, TEST_EXTINGUISH_FLUID_FLOWING)
                .block(TEST_EXTINGUISH_FLUID_BLOCK);
    }

    public static final RegistryObject<BlockEntityType<TestBlockEntity>> TEST_BLOCK_ENTITY =
            BLOCK_ENTITIES.register("test_block_entity",
                    () -> BlockEntityType.Builder.of(TestBlockEntity::new, TEST_ENTITY_BLOCK.get()).build(null));
    public static final RegistryObject<BlockEntityType<TestItemHandlerBlockEntity>> TEST_ITEM_HANDLER_BLOCK_ENTITY =
            BLOCK_ENTITIES.register("test_item_handler_block_entity",
                    () -> BlockEntityType.Builder.of(TestItemHandlerBlockEntity::new, TEST_ITEM_HANDLER_BLOCK.get()).build(null));

    public TestMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        FLUID_TYPES.register(modBus);
        FLUIDS.register(modBus);
        modBus.addListener(this::onRegisterCapabilities);
        modBus.addListener(this::onCommonSetup);

        TestNetwork.init();

        MinecraftForge.EVENT_BUS.addGenericListener(BlockEntity.class, this::onAttachBlockEntityCaps);
        MinecraftForge.EVENT_BUS.addListener(this::onRegisterCommands);
        MinecraftForge.EVENT_BUS.addListener(this::onRegisterStructureConversions);
    }

    private void onRegisterStructureConversions(RegisterStructureConversionsEvent event) {
        event.register(
                "rotcennoc_testmod:legacy_keep",
                StructuresBecomeConfiguredFix.Conversion.trivial("rotcennoc_testmod:modern_keep")
        );
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> BrewingRecipeRegistry.addRecipe(
                Ingredient.of(Items.GLASS_BOTTLE),
                Ingredient.of(TEST_FUEL_REMAINDER_ITEM.get()),
                new ItemStack(Items.HONEY_BOTTLE)
        ));
    }

    private void onRegisterCapabilities(RegisterCapabilitiesEvent event) {
        event.register(TestCounterCapability.ITestCounter.class);
    }

    private void onAttachBlockEntityCaps(AttachCapabilitiesEvent<BlockEntity> event) {
        if (event.getObject() instanceof TestBlockEntity) {
            TestCounterCapability.Provider provider = new TestCounterCapability.Provider(0);
            event.addCapability(BLOCK_ENTITY_CAP_KEY, provider);
            event.addListener(provider::invalidate);
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("rotcennoc_echo")
                        .then(Commands.argument("msg", StringArgumentType.word())
                                .executes(ctx -> {
                                    String msg = StringArgumentType.getString(ctx, "msg");
                                    TestHooks.emit("TestCommand.echo", "msg", msg);
                                    return msg.length();
                                }))
        );
    }
}
