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

/** AbstractFurnaceBlockEntity#serverTick with random fuel, counts, NBT, burn-time events and output slot. */
final class FurnaceTickCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    private JsonObject fuelEvent;

    private final Consumer<FurnaceFuelBurnTimeEvent> onFuel = event -> fuelBurnTime(event);

    FurnaceTickCases(ServerLevel level, CaseRecorder rec) {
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
        if (!c.get("output").isJsonNull()) {
            items.set(2, stack(c.getAsJsonObject("output")));
        }
        CompoundTag tag = new CompoundTag();
        ContainerHelper.saveAllItems(tag, items);
        int total = kind.equals("furnace") ? 200 : 100;
        int cookTime = switch (c.get("cook").getAsString()) {
            case "last" -> total - 1;
            case "mid" -> total / 2;
            default -> 0;
        };
        tag.putShort("BurnTime", (short) litTime);
        tag.putShort("CookTime", (short) cookTime);
        tag.putShort("CookTimeTotal", (short) total);

        fuelEvent = c.getAsJsonObject("fuelEvent");
        level.getRandom().setSeed(c.get("levelSeed").getAsLong());
        String loaded = CaseRecorder.outcome(() -> furnace.load(tag));
        JsonObject fuelResult = new JsonObject();
        boolean[] isFuel = new boolean[1];
        fuelResult.addProperty("outcome", CaseRecorder.outcome(
                () -> isFuel[0] = AbstractFurnaceBlockEntity.isFuel(items.get(1).copy())));
        fuelResult.addProperty("isFuel", isFuel[0]);
        fuelResult.addProperty("load", loaded);
        rec.result("AbstractFurnaceBlockEntity.isFuel", fuelResult);

        int ticks = c.get("ticks").getAsInt();
        for (int t = 0; t < ticks; t++) {
            String outcome = CaseRecorder.outcome(() ->
                    AbstractFurnaceBlockEntity.serverTick(level, pos, level.getBlockState(pos), furnace));
            JsonObject after = new JsonObject();
            after.addProperty("tickIndex", t);
            after.addProperty("outcome", outcome);
            for (int slot = 0; slot < 3; slot++) {
                after.add("slot" + slot, NbtJson.itemStack(furnace.getItem(slot)));
            }
            CompoundTag saved = furnace.saveWithoutMetadata();
            for (String key : new String[]{"BurnTime", "CookTime", "CookTimeTotal", "RecipesUsed"}) {
                after.add(key, NbtJson.toJson(saved.get(key)));
            }
            BlockState state = level.getBlockState(pos);
            after.addProperty("lit", state.hasProperty(AbstractFurnaceBlock.LIT)
                    && state.getValue(AbstractFurnaceBlock.LIT));
            rec.result("AbstractFurnaceBlockEntity.serverTick", after);
        }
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
