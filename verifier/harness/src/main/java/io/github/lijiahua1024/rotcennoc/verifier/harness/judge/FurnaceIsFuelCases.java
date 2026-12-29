package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;

import java.util.function.Consumer;

/** AbstractFurnaceBlockEntity#isFuel (m_58399_) with random fuel items, counts and burn-time events. */
final class FurnaceIsFuelCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;
    private JsonObject fuelEvent;

    private final Consumer<FurnaceFuelBurnTimeEvent> onFuel = event -> fuelBurnTime(event);

    FurnaceIsFuelCases(CaseRecorder rec) {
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
        String itemId = c.get("item").getAsString();
        ItemStack stack;
        if ("minecraft:air".equals(itemId)) {
            stack = ItemStack.EMPTY;
        } else {
            stack = new ItemStack(CaseRecorder.item(c.get("item")), c.get("count").getAsInt());
            if (c.has("remTag")) {
                stack.getOrCreateTag().putString("rem_tag", c.get("remTag").getAsString());
            }
        }
        fuelEvent = c.getAsJsonObject("event");
        JsonObject out = new JsonObject();
        boolean[] result = new boolean[1];
        out.addProperty("outcome", CaseRecorder.outcome(
                () -> result[0] = AbstractFurnaceBlockEntity.isFuel(stack)));
        out.addProperty("isFuel", result[0]);
        fuelEvent = null;
        out.add("stack", NbtJson.itemStack(stack));
        rec.result("AbstractFurnaceBlockEntity.isFuel", out);
    }
}
