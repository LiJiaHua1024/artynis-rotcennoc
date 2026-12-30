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
import net.minecraft.world.scores.Score;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Machine-recorded world observations (D33, task 30 item 3): captures entities, blocks, block
 * entities, inventories, and scoreboard state automatically without submitter-specified reads.
 */
final class Observe {
    private static final int MIN_Y_OFFSET = -2;
    private static final int MAX_Y_OFFSET = 16;

    private final ScriptRunner runner;
    private final MinecraftServer server;
    private final ServerLevel level;

    Observe(ScriptRunner runner, MinecraftServer server, ServerLevel level) {
        this.runner = runner;
        this.server = server;
        this.level = level;
    }

    /** Captures a full deterministic snapshot of tracked entities, arena entities, blocks, and scores. */
    JsonObject snapshot() {
        JsonObject out = new JsonObject();
        out.add("entities", snapshotEntities());
        out.add("blocks", snapshotBlocks());
        out.add("scoreboard", snapshotScoreboard());
        return out;
    }

    private JsonObject snapshotEntities() {
        JsonObject out = new JsonObject();
        JsonObject refsObj = new JsonObject();
        Set<Entity> tracked = new HashSet<>();
        List<String> refNames = new ArrayList<>(runner.refs.keySet());
        Collections.sort(refNames);
        for (String ref : refNames) {
            Entity e = runner.refs.get(ref);
            tracked.add(e);
            refsObj.add(ref, describeEntity(e, true));
        }
        out.add("refs", refsObj);

        int r = runner.radius;
        AABB area = new AABB(
                runner.origin.getX() - r, runner.origin.getY() - 4, runner.origin.getZ() - r,
                runner.origin.getX() + r + 1, runner.origin.getY() + 32, runner.origin.getZ() + r + 1
        );
        List<JsonObject> extras = new ArrayList<>();
        for (Entity found : level.getEntities((Entity) null, area,
                e -> !(e instanceof ServerPlayer) && !tracked.contains(e))) {
            extras.add(describeEntity(found, false));
        }
        extras.sort((a, b) -> a.toString().compareTo(b.toString()));
        JsonArray extraArr = new JsonArray();
        extras.forEach(extraArr::add);
        out.add("arena", extraArr);
        return out;
    }

    private JsonObject snapshotBlocks() {
        Map<String, JsonObject> blocks = new TreeMap<>();
        int r = runner.radius;
        BlockPos origin = runner.origin;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = MIN_Y_OFFSET; dy <= MAX_Y_OFFSET; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    BlockState state = level.getBlockState(cursor);
                    if (!state.isAir()) {
                        blocks.put(dx + "," + dy + "," + dz, describeBlockAt(cursor.immutable(), state));
                    }
                }
            }
        }
        for (BlockPos touched : runner.touchedBlocks) {
            int dx = touched.getX() - origin.getX();
            int dy = touched.getY() - origin.getY();
            int dz = touched.getZ() - origin.getZ();
            String key = dx + "," + dy + "," + dz;
            if (!blocks.containsKey(key)) {
                BlockState state = level.getBlockState(touched);
                if (!state.isAir()) {
                    blocks.put(key, describeBlockAt(touched, state));
                }
            }
        }
        JsonObject out = new JsonObject();
        for (Map.Entry<String, JsonObject> e : blocks.entrySet()) {
            out.add(e.getKey(), e.getValue());
        }
        return out;
    }

    private JsonObject describeBlockAt(BlockPos pos, BlockState state) {
        JsonObject o = new JsonObject();
        o.addProperty("state", describeBlockState(state));
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) {
            CompoundTag tag = be.saveWithFullMetadata();
            if (tag.contains("x") && tag.contains("y") && tag.contains("z")) {
                tag.putInt("x", tag.getInt("x") - runner.origin.getX());
                tag.putInt("y", tag.getInt("y") - runner.origin.getY());
                tag.putInt("z", tag.getInt("z") - runner.origin.getZ());
            }
            o.add("blockEntity", nbt(tag));
        }
        return o;
    }

    private JsonObject snapshotScoreboard() {
        Scoreboard scoreboard = server.getScoreboard();
        List<Objective> objectives = new ArrayList<>(scoreboard.getObjectives());
        objectives.sort((a, b) -> a.getName().compareTo(b.getName()));
        JsonObject out = new JsonObject();
        for (Objective obj : objectives) {
            Map<String, Integer> scores = new TreeMap<>();
            for (Score score : scoreboard.getPlayerScores(obj)) {
                scores.put(score.getOwner(), score.getScore());
            }
            JsonObject objJson = new JsonObject();
            for (Map.Entry<String, Integer> e : scores.entrySet()) {
                objJson.addProperty(e.getKey(), e.getValue());
            }
            out.add(obj.getName(), objJson);
        }
        return out;
    }

    private JsonObject describeEntity(Entity entity, boolean includeFullNbt) {
        JsonObject o = new JsonObject();
        o.addProperty("type", entityType(entity));
        o.addProperty("alive", entity.isAlive());
        o.addProperty("removed", entity.isRemoved());
        o.add("pos", relative(entity.position()));
        o.add("motion", vec3(entity.getDeltaMovement()));
        o.addProperty("onGround", entity.onGround());
        o.addProperty("onFire", entity.getRemainingFireTicks() > 0);
        o.addProperty("sneaking", entity.isShiftKeyDown());
        o.addProperty("sprinting", entity.isSprinting());
        o.addProperty("fallDistance", round(entity.fallDistance));
        if (entity instanceof LivingEntity living) {
            describeLiving(living, o);
        }
        if (entity instanceof ServerPlayer player) {
            o.addProperty("food", player.getFoodData().getFoodLevel());
            o.addProperty("xpLevel", player.experienceLevel);
            o.add("inventory", describeInventory(player));
        }
        if (entity instanceof ItemEntity dropped) {
            o.add("item", describeItem(dropped.getItem()));
        }
        if (includeFullNbt) {
            CompoundTag saved = entity.saveWithoutId(new CompoundTag());
            saved.remove("Pos");
            o.add("nbt", nbt(saved));
        }
        return o;
    }

    private static void describeLiving(LivingEntity living, JsonObject o) {
        o.addProperty("health", round(living.getHealth()));
        o.addProperty("maxHealth", round(living.getMaxHealth()));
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
        o.add("mainHand", describeItem(living.getMainHandItem()));
        o.add("offHand", describeItem(living.getOffhandItem()));
    }

    private static JsonArray describeInventory(ServerPlayer player) {
        JsonArray slots = new JsonArray();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                JsonObject slot = describeItem(stack).getAsJsonObject();
                slot.addProperty("slot", i);
                slots.add(slot);
            }
        }
        return slots;
    }

    static String describeBlockState(BlockState state) {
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

    static String entityType(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    JsonArray relative(Vec3 at) {
        JsonArray a = new JsonArray();
        a.add(round(at.x - runner.origin.getX()));
        a.add(round(at.y - runner.origin.getY()));
        a.add(round(at.z - runner.origin.getZ()));
        return a;
    }

    JsonArray relativeBlock(BlockPos pos) {
        JsonArray a = new JsonArray();
        a.add(pos.getX() - runner.origin.getX());
        a.add(pos.getY() - runner.origin.getY());
        a.add(pos.getZ() - runner.origin.getZ());
        return a;
    }

    private static JsonArray vec3(Vec3 v) {
        JsonArray a = new JsonArray();
        a.add(round(v.x));
        a.add(round(v.y));
        a.add(round(v.z));
        return a;
    }

    static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    static JsonElement describeItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return JsonNull.INSTANCE;
        }
        JsonObject o = new JsonObject();
        o.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        o.addProperty("count", stack.getCount());
        o.add("tag", stack.getTag() == null ? JsonNull.INSTANCE : nbt(stack.getTag()));
        return o;
    }

    /** NBT as JSON with sorted keys; numbers keep their SNBT type suffix. */
    static JsonElement nbt(Tag tag) {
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
