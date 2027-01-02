package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.behavior.HarvestFarmland;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.PlantType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0783: {@code net/minecraft/world/entity/ai/behavior/HarvestFarmland#m_6725_} (tick).
 *
 * <p>Covers {@code HarvestFarmland.java.patch#2.1}: planting {@link IPlantable} items whose
 * {@link PlantType} is {@link PlantType#CROP} onto empty farmland.
 */
public final class Q0783Scenario implements QuestionScenario {
    private static final ResourceLocation CROP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0783_crop_plantable");
    private static final ResourceLocation DESERT_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0783_desert_plantable");
    private static final ResourceLocation NON_PLANTABLE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0783_tagged_non_plantable");
    private static final BlockPos FARMLAND_POS = QuestionArena.ORIGIN.below();
    private static final BlockPos CROP_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0783";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item cropPlantable = getOrRegisterPlantable(CROP_ITEM_ID, 0);
        Item desertPlantable = getOrRegisterPlantable(DESERT_ITEM_ID, 1);
        Item nonPlantable = getOrRegisterPlantable(NON_PLANTABLE_ITEM_ID, 2);

        Holder.Reference<Item> cropHolder = cropPlantable.builtInRegistryHolder();
        Holder.Reference<Item> desertHolder = desertPlantable.builtInRegistryHolder();
        Holder.Reference<Item> nonPlantableHolder = nonPlantable.builtInRegistryHolder();
        cropHolder.bindTags(List.of(ItemTags.VILLAGER_PLANTABLE_SEEDS));
        desertHolder.bindTags(List.of(ItemTags.VILLAGER_PLANTABLE_SEEDS));
        nonPlantableHolder.bindTags(List.of(ItemTags.VILLAGER_PLANTABLE_SEEDS));

        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean origGriefing = mobGriefing.get();
        mobGriefing.set(true, server);

        Villager villager = EntityType.VILLAGER.create(level);
        if (villager == null) {
            throw new IllegalStateException("Failed to create Villager");
        }
        villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.FARMER));
        villager.setNoAi(true);
        villager.setNoGravity(true);

        try {
            runCase(ctx, level, villager, "custom_crop_plantable", new ItemStack(cropPlantable, 2), 100L);
            runCase(ctx, level, villager, "custom_desert_plantable", new ItemStack(desertPlantable, 2), 200L);
            runCase(ctx, level, villager, "non_plantable_tagged", new ItemStack(nonPlantable, 2), 300L);
        } finally {
            cropHolder.bindTags(List.of());
            desertHolder.bindTags(List.of());
            nonPlantableHolder.bindTags(List.of());
            villager.getInventory().clearContent();
            level.setBlock(CROP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(FARMLAND_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            mobGriefing.set(origGriefing, server);
            villager.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Villager villager,
                                String caseName, ItemStack inventoryStack, long gameTime) {
        villager.getInventory().clearContent();
        villager.getInventory().setItem(0, inventoryStack.copy());
        // Keep vanilla wheat seeds in slot 1 so Villager#hasFarmSeeds() passes while slot 0 is checked first.
        villager.getInventory().setItem(1, new ItemStack(Items.WHEAT_SEEDS, 1));
        villager.setPos(CROP_POS.getX() + 0.5, CROP_POS.getY(), CROP_POS.getZ() + 0.5);
        villager.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
        villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        villager.getBrain().setMemory(MemoryModuleType.SECONDARY_JOB_SITE,
                List.of(GlobalPos.of(level.dimension(), FARMLAND_POS)));
        level.setBlock(FARMLAND_POS, Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(CROP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);

        HarvestFarmland behavior = new HarvestFarmland();
        boolean started = behavior.tryStart(level, villager, gameTime);
        if (started) {
            behavior.tickOrStop(level, villager, gameTime);
        }

        BlockState afterState = level.getBlockState(CROP_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("started", started);
        out.addProperty("plantedBlock", BuiltInRegistries.BLOCK.getKey(afterState.getBlock()).toString());
        out.addProperty("remainingCount", villager.getInventory().getItem(0).getCount());
        ctx.recordReturn("HarvestFarmland.tick", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterPlantable(ResourceLocation id, int kind) {
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (ForgeRegistries.ITEMS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item;
            if (kind == 0) {
                item = new CropPlantableItem();
            } else if (kind == 1) {
                item = new DesertPlantableItem();
            } else {
                item = new Item(new Item.Properties());
            }
            itemReg.register(id, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static final class CropPlantableItem extends Item implements IPlantable {
        CropPlantableItem() {
            super(new Item.Properties());
        }

        @Override
        public PlantType getPlantType(BlockGetter level, BlockPos pos) {
            return PlantType.CROP;
        }

        @Override
        public BlockState getPlant(BlockGetter level, BlockPos pos) {
            return Blocks.WHEAT.defaultBlockState();
        }
    }

    private static final class DesertPlantableItem extends Item implements IPlantable {
        DesertPlantableItem() {
            super(new Item.Properties());
        }

        @Override
        public PlantType getPlantType(BlockGetter level, BlockPos pos) {
            return PlantType.DESERT;
        }

        @Override
        public BlockState getPlant(BlockGetter level, BlockPos pos) {
            return Blocks.CACTUS.defaultBlockState();
        }
    }
}
