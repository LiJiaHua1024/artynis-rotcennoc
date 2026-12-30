package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.common.collect.Multimap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ItemAttributeModifierEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** ItemStack#getAttributeModifiers with random NBT modifiers and random event edits, for all six slots. */
final class AttributeModifierCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    private ItemStack stack;
    private JsonObject eventSpec;

    private final Consumer<ItemAttributeModifierEvent> onModifiers = event -> modifierEvent(event);

    AttributeModifierCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void open() {
        MinecraftForge.EVENT_BUS.addListener(onModifiers);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onModifiers);
        stack = null;
    }

    private void modifierEvent(ItemAttributeModifierEvent event) {
        if (stack == null || event.getItemStack() != stack) {
            return;
        }
        String wantedSlot = eventSpec.get("slot").isJsonNull() ? null : eventSpec.get("slot").getAsString();
        if (wantedSlot != null && !event.getSlotType().getName().equals(wantedSlot)) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("slot", event.getSlotType().getName());
        data.add("before", rows(event.getModifiers()));
        JsonArray applied = new JsonArray();
        for (JsonElement element : eventSpec.getAsJsonArray("ops")) {
            JsonObject op = element.getAsJsonObject();
            switch (op.get("type").getAsString()) {
                case "add" -> applied.add("add " + event.addModifier(attribute(op), modifier(op)));
                case "removeAttribute" ->
                        applied.add("removeAttribute " + event.removeAttribute(attribute(op)).size());
                case "removeModifier" -> {
                    List<Map.Entry<Attribute, AttributeModifier>> entries =
                            new ArrayList<>(event.getModifiers().entries());
                    entries.sort(Comparator.comparing(AttributeModifierCases::row));
                    if (!entries.isEmpty()) {
                        Map.Entry<Attribute, AttributeModifier> picked =
                                entries.get(op.get("index").getAsInt() % entries.size());
                        applied.add("removeModifier " + event.removeModifier(picked.getKey(), picked.getValue()));
                    }
                }
                case "clear" -> {
                    event.clearModifiers();
                    applied.add("clear");
                }
                default -> throw new IllegalArgumentException("Unknown op " + op);
            }
        }
        data.add("applied", applied);
        data.add("after", rows(event.getModifiers()));
        rec.event("ItemAttributeModifierEvent", data);
    }

    @Override
    public void run(JsonObject c) {
        ItemStack target = new ItemStack(CaseRecorder.item(c.get("item")));
        boolean noTag = c.has("noTag") && c.get("noTag").getAsBoolean();
        if (!noTag) {
            CompoundTag tag = target.getOrCreateTag();
            tag.putString(c.get("markerKey").getAsString(), c.get("marker").getAsString());
            if (c.get("boost").getAsBoolean()) {
                tag.putBoolean("boost", true);
            }
            if (!c.get("nbtModifiers").isJsonNull()) {
                ListTag list = new ListTag();
                for (JsonElement element : c.getAsJsonArray("nbtModifiers")) {
                    JsonObject m = element.getAsJsonObject();
                    CompoundTag saved = new CompoundTag();
                    saved.putString("AttributeName", m.get("attribute").getAsString());
                    saved.putString("Name", m.get("name").getAsString());
                    saved.putDouble("Amount", m.get("amount").getAsDouble());
                    saved.putInt("Operation", m.get("operation").getAsInt());
                    saved.putUUID("UUID", UUID.fromString(m.get("uuid").getAsString()));
                    if (!m.get("slot").isJsonNull()) {
                        saved.putString("Slot", m.get("slot").getAsString());
                    }
                    list.add(saved);
                }
                tag.put("AttributeModifiers", list);
            }
        }

        eventSpec = c.getAsJsonObject("event");
        stack = target;
        JsonObject result = new JsonObject();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            result.addProperty(slot.getName() + ".outcome", CaseRecorder.outcome(
                    () -> result.add(slot.getName(), rows(target.getAttributeModifiers(slot)))));
        }
        stack = null;
        result.add("stack", NbtJson.itemStack(target));
        rec.result("ItemStack.getAttributeModifiers", result);
    }

    private static Attribute attribute(JsonObject op) {
        return BuiltInRegistries.ATTRIBUTE.get(new ResourceLocation(op.get("attribute").getAsString()));
    }

    private static AttributeModifier modifier(JsonObject op) {
        return new AttributeModifier(UUID.fromString(op.get("uuid").getAsString()), op.get("name").getAsString(),
                op.get("amount").getAsDouble(), AttributeModifier.Operation.fromValue(op.get("operation").getAsInt()));
    }

    private static String row(Map.Entry<Attribute, AttributeModifier> entry) {
        AttributeModifier m = entry.getValue();
        return BuiltInRegistries.ATTRIBUTE.getKey(entry.getKey()) + "|" + m.getId() + "|" + m.getName() + "|"
                + m.getOperation().name() + "|" + NbtJson.d(m.getAmount());
    }

    private static JsonArray rows(Multimap<Attribute, AttributeModifier> modifiers) {
        List<String> rows = new ArrayList<>();
        for (Map.Entry<Attribute, AttributeModifier> entry : modifiers.entries()) {
            rows.add(row(entry));
        }
        rows.sort(String::compareTo);
        JsonArray out = new JsonArray();
        rows.forEach(out::add);
        return out;
    }
}
