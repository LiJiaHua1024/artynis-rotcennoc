package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;

import java.util.function.Consumer;

/** AbstractFurnaceBlockEntity#getBurnDuration (m_7743_) observed through serverTick on a random fuel. */
final class FurnaceBurnDurationCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;
    private JsonObject fuelEvent;

    private final Consumer<FurnaceFuelBurnTimeEvent> onFuel = event -> fuelBurnTime(event);

    FurnaceBurnDurationCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        MinecraftForge.EVENT_BUS.addListener(onFuel);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onFuel);
        fuelEvent = null;
    }

    private void fuelBurnTime(FurnaceFuelBurnTimeEvent event) {
        if (fuelEvent == null) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("item", CaseRecorder.id(event.getItemStack().getItem()));
        data.addProperty("count", event.getItemStack().getCount());
        data.addProperty("recipeType", String.valueOf(event.getRecipeType()));
        data.addProperty("in", event.getBurnTime());
        switch (fuelEvent.get("action").getAsString()) {
            case "set" -> event.setBurnTime(fuelEvent.get("value").getAsInt());
            case "zero" -> event.setBurnTime(0);
            case "cancel" -> event.setCanceled(true);
            default -> {
            }
        }
        data.addProperty("out", event.getBurnTime());
        data.addProperty("canceled", event.isCanceled());
        rec.event("FurnaceFuelBurnTimeEvent", data);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        String kind = c.get("kind").getAsString();
        Block block = switch (kind) {
            case "furnace" -> Blocks.FURNACE;
            case "blast_furnace" -> Blocks.BLAST_FURNACE;
            case "smoker" -> Blocks.SMOKER;
            default -> throw new IllegalArgumentException("Unknown furnace kind " + kind);
        };
        int litTime = c.get("litTime").getAsInt();
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos, block.defaultBlockState().setValue(AbstractFurnaceBlock.LIT, litTime > 0), 3);
        AbstractFurnaceBlockEntity furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);

        NonNullList<ItemStack> items = NonNullList.withSize(3, ItemStack.EMPTY);
        items.set(0, stack(c.getAsJsonObject("input")));
        items.set(1, stack(c.getAsJsonObject("fuel")));
        CompoundTag tag = new CompoundTag();
        ContainerHelper.saveAllItems(tag, items);
        int total = "furnace".equals(kind) ? 200 : 100;
        tag.putShort("BurnTime", (short) litTime);
        tag.putShort("CookTime", (short) 0);
        tag.putShort("CookTimeTotal", (short) total);

        fuelEvent = c.getAsJsonObject("fuelEvent");
        level.getRandom().setSeed(c.get("levelSeed").getAsLong());
        JsonObject out = new JsonObject();
        out.addProperty("load", CaseRecorder.outcome(() -> furnace.load(tag)));
        int ticks = c.get("ticks").getAsInt();
        out.addProperty("tick", CaseRecorder.outcome(() -> {
            for (int i = 0; i < ticks; i++) {
                AbstractFurnaceBlockEntity.serverTick(level, pos, level.getBlockState(pos), furnace);
            }
        }));
        CompoundTag saved = furnace.saveWithoutMetadata();
        out.addProperty("burnTime", saved.getShort("BurnTime"));
        out.addProperty("cookTime", saved.getShort("CookTime"));
        BlockState state = level.getBlockState(pos);
        out.addProperty("lit", state.hasProperty(AbstractFurnaceBlock.LIT) && state.getValue(AbstractFurnaceBlock.LIT));
        out.add("slot0", NbtJson.itemStack(furnace.getItem(0)));
        out.add("slot1", NbtJson.itemStack(furnace.getItem(1)));
        out.add("slot2", NbtJson.itemStack(furnace.getItem(2)));
        rec.result("AbstractFurnaceBlockEntity.burnDuration", out);
        fuelEvent = null;

        furnace.clearContent();
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), 3);
        for (Entity e : level.getEntities((Entity) null, new AABB(pos).inflate(4.0),
                entity -> entity instanceof ItemEntity || entity instanceof ExperienceOrb)) {
            e.discard();
        }
    }

    private static ItemStack stack(JsonObject s) {
        ItemStack stack = new ItemStack(CaseRecorder.item(s.get("item")), s.get("count").getAsInt());
        if (s.has("remTag")) {
            stack.getOrCreateTag().putString("rem_tag", s.get("remTag").getAsString());
        }
        return stack;
    }
}
