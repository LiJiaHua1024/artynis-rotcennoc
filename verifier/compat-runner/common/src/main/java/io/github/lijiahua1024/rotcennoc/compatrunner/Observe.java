package io.github.lijiahua1024.rotcennoc.compatrunner;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The read operations: what a script records and the judge compares. */
final class Observe {
    private final ScriptRunner runner;
    private final MinecraftServer server;
    private final ServerLevel level;

    Observe(ScriptRunner runner, MinecraftServer server, ServerLevel level) {
        this.runner = runner;
        this.server = server;
        this.level = level;
    }

    void read(String op, JsonObject step, JsonObject out) {
        switch (op) {
            case "read_block" -> readBlock(step, out);
            case "read_entity" -> out.add("entity", entity(required(step, "ref"), step));
            case "read_entities" -> readEntities(step, out);
            case "read_inventory" -> readInventory(step, out);
            case "read_score" -> readScore(step, out);
            default -> throw new IllegalArgumentException("unknown op " + op);
        }
    }

    private Entity required(JsonObject step, String key) {
        Entity found = runner.refs.get(Ops.str(step, key));
        if (found == null) {
            throw new IllegalStateException("unknown ref " + Ops.str(step, key));
        }
        return found;
    }

    private void readBlock(JsonObject step, JsonObject out) {
        JsonArray at = step.getAsJsonArray("pos");
        BlockPos pos = runner.origin.offset(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
        out.addProperty("state", describe(level.getBlockState(pos)));
        if (step.has("nbt") && step.get("nbt").getAsBoolean()) {
            BlockEntity be = level.getBlockEntity(pos);
            out.add("blockEntity", be == null ? JsonNull.INSTANCE : nbt(be.saveWithFullMetadata()));
        }
    }

    private static String describe(BlockState state) {
        StringBuilder text = new StringBuilder(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        List<String> properties = new ArrayList<>();
        for (Map.Entry<Property<?>, Comparable<?>> entry : state.getValues().entrySet()) {
            properties.add(entry.getKey().getName() + "=" + valueName(entry.getKey(), entry.getValue()));
        }
        Collections.sort(properties);
        if (!properties.isEmpty()) {
            text.append('[').append(String.join(",", properties)).append(']');
        }
        return text.toString();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String valueName(Property<T> property, Comparable<?> value) {
        return property.getName((T) value);
    }

    private JsonObject entity(Entity entity, JsonObject step) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type(entity));
        o.addProperty("alive", entity.isAlive());
        o.addProperty("removed", entity.isRemoved());
        o.add("pos", relative(entity.position()));
        o.addProperty("onGround", entity.onGround());
        o.addProperty("onFire", entity.getRemainingFireTicks() > 0);
        o.addProperty("sneaking", entity.isShiftKeyDown());
        o.addProperty("sprinting", entity.isSprinting());
        o.addProperty("fallDistance", round(entity.fallDistance));
        if (entity instanceof LivingEntity living) {
            living(living, o);
        }
        if (entity instanceof ServerPlayer player) {
            o.addProperty("food", player.getFoodData().getFoodLevel());
            o.addProperty("xpLevel", player.experienceLevel);
        }
        if (step != null && step.has("nbt_keys")) {
            CompoundTag saved = entity.saveWithoutId(new CompoundTag());
            JsonObject keys = new JsonObject();
            for (JsonElement key : step.getAsJsonArray("nbt_keys")) {
                String name = key.getAsString();
                keys.add(name, saved.contains(name) ? nbt(saved.get(name)) : JsonNull.INSTANCE);
            }
            o.add("nbt", keys);
        }
        return o;
    }

    private static void living(LivingEntity living, JsonObject o) {
        o.addProperty("health", living.getHealth());
        o.addProperty("maxHealth", living.getMaxHealth());
        o.addProperty("isBlocking", living.isBlocking());
        o.addProperty("isUsingItem", living.isUsingItem());
        o.addProperty("onClimbable", living.onClimbable());
        o.addProperty("sleeping", living.isSleeping());
        o.addProperty("hurtTime", living.hurtTime);
        o.addProperty("armor", living.getArmorValue());
        List<String> effects = new ArrayList<>();
        for (MobEffectInstance effect : living.getActiveEffects()) {
            effects.add(BuiltInRegistries.MOB_EFFECT.getKey(effect.getEffect()) + ":" + effect.getAmplifier()
                    + ":" + effect.getDuration());
        }
        Collections.sort(effects);
        JsonArray list = new JsonArray();
        effects.forEach(list::add);
        o.add("effects", list);
        o.add("mainHand", item(living.getMainHandItem()));
        o.add("offHand", item(living.getOffhandItem()));
    }

    private void readEntities(JsonObject step, JsonObject out) {
        JsonArray box = step.getAsJsonArray("box");
        Vec3 min = absolute(box.get(0).getAsJsonArray());
        Vec3 max = absolute(box.get(1).getAsJsonArray());
        String wanted = step.has("type") ? Ops.str(step, "type") : null;
        AABB area = new AABB(min.x, min.y, min.z, max.x, max.y, max.z);
        List<JsonObject> described = new ArrayList<>();
        for (Entity found : level.getEntities((Entity) null, area,
                e -> !(e instanceof ServerPlayer) && (wanted == null || type(e).equals(wanted)))) {
            JsonObject o = new JsonObject();
            o.addProperty("type", type(found));
            o.add("pos", relative(found.position()));
            if (found instanceof ItemEntity dropped) {
                o.add("item", item(dropped.getItem()));
            }
            described.add(o);
        }
        described.sort((a, b) -> a.toString().compareTo(b.toString()));
        JsonArray list = new JsonArray();
        described.forEach(list::add);
        out.addProperty("count", described.size());
        out.add("entities", list);
    }

    private void readInventory(JsonObject step, JsonObject out) {
        if (!(required(step, "ref") instanceof ServerPlayer player)) {
            throw new IllegalStateException(Ops.str(step, "ref") + " is not a player");
        }
        JsonArray slots = new JsonArray();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                JsonObject slot = item(stack).getAsJsonObject();
                slot.addProperty("slot", i);
                slots.add(slot);
            }
        }
        out.add("slots", slots);
    }

    private void readScore(JsonObject step, JsonObject out) {
        Scoreboard scoreboard = server.getScoreboard();
        Objective objective = scoreboard.getObjective(Ops.str(step, "objective"));
        String holder = Ops.str(step, "holder");
        if (objective == null || !scoreboard.hasPlayerScore(holder, objective)) {
            out.add("value", JsonNull.INSTANCE);
        } else {
            out.addProperty("value", scoreboard.getOrCreatePlayerScore(holder, objective).getScore());
        }
    }

    private static String type(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private Vec3 absolute(JsonArray a) {
        return new Vec3(runner.origin.getX() + a.get(0).getAsDouble(), runner.origin.getY() + a.get(1).getAsDouble(),
                runner.origin.getZ() + a.get(2).getAsDouble());
    }

    private JsonArray relative(Vec3 at) {
        JsonArray a = new JsonArray();
        a.add(round(at.x - runner.origin.getX()));
        a.add(round(at.y - runner.origin.getY()));
        a.add(round(at.z - runner.origin.getZ()));
        return a;
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static JsonElement item(ItemStack stack) {
        if (stack.isEmpty()) {
            return JsonNull.INSTANCE;
        }
        JsonObject o = new JsonObject();
        o.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        o.addProperty("count", stack.getCount());
        o.add("tag", stack.getTag() == null ? JsonNull.INSTANCE : nbt(stack.getTag()));
        return o;
    }

    /** NBT as JSON with sorted keys; numbers keep their SNBT type suffix. */
    private static JsonElement nbt(Tag tag) {
        if (tag instanceof CompoundTag compound) {
            JsonObject o = new JsonObject();
            List<String> keys = new ArrayList<>(compound.getAllKeys());
            Collections.sort(keys);
            for (String key : keys) {
                o.add(key, nbt(compound.get(key)));
            }
            return o;
        }
        if (tag instanceof CollectionTag<?> collection) {
            JsonArray a = new JsonArray();
            for (Tag element : collection) {
                a.add(nbt(element));
            }
            return a;
        }
        if (tag instanceof StringTag) {
            return new JsonPrimitive(tag.getAsString());
        }
        return new JsonPrimitive("#" + tag.getAsString());
    }
}
