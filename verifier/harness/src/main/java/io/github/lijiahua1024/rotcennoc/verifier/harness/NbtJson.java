package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.TreeSet;

/**
 * Deterministic, type-preserving serialization of Minecraft NBT, values, blocks, items, and entities
 * following verifier/README.md (floats as "5.5f", doubles as "5.5d", NBT numbers as SNBT-typed values).
 */
public final class NbtJson {
    private NbtJson() {
    }

    public static String f(float v) {
        return Float.toString(v) + "f";
    }

    public static String d(double v) {
        return Double.toString(v) + "d";
    }

    public static JsonElement toJson(Tag tag) {
        if (tag == null) {
            return JsonNull.INSTANCE;
        }
        if (tag instanceof CompoundTag compound) {
            JsonObject obj = new JsonObject();
            for (String key : new TreeSet<>(compound.getAllKeys())) {
                obj.add(key, toJson(compound.get(key)));
            }
            return obj;
        }
        if (tag instanceof ListTag list) {
            JsonArray arr = new JsonArray();
            for (Tag element : list) {
                arr.add(toJson(element));
            }
            return arr;
        }
        if (tag instanceof ByteTag b) {
            return new JsonPrimitive(b.getAsByte() + "b");
        }
        if (tag instanceof ShortTag s) {
            return new JsonPrimitive(s.getAsShort() + "s");
        }
        if (tag instanceof IntTag i) {
            return new JsonPrimitive(i.getAsInt());
        }
        if (tag instanceof LongTag l) {
            return new JsonPrimitive(l.getAsLong() + "L");
        }
        if (tag instanceof FloatTag fl) {
            return new JsonPrimitive(f(fl.getAsFloat()));
        }
        if (tag instanceof DoubleTag db) {
            return new JsonPrimitive(d(db.getAsDouble()));
        }
        if (tag instanceof StringTag st) {
            return new JsonPrimitive(st.getAsString());
        }
        if (tag instanceof ByteArrayTag ba) {
            JsonArray arr = new JsonArray();
            for (byte b : ba.getAsByteArray()) {
                arr.add(b + "b");
            }
            return arr;
        }
        if (tag instanceof IntArrayTag ia) {
            JsonArray arr = new JsonArray();
            for (int v : ia.getAsIntArray()) {
                arr.add(v);
            }
            return arr;
        }
        if (tag instanceof LongArrayTag la) {
            JsonArray arr = new JsonArray();
            for (long v : la.getAsLongArray()) {
                arr.add(v + "L");
            }
            return arr;
        }
        return new JsonPrimitive(tag.getAsString());
    }

    public static JsonArray pos(BlockPos pos) {
        JsonArray arr = new JsonArray();
        arr.add(pos.getX());
        arr.add(pos.getY());
        arr.add(pos.getZ());
        return arr;
    }

    public static JsonArray vec3(Vec3 vec) {
        JsonArray arr = new JsonArray();
        arr.add(d(vec.x));
        arr.add(d(vec.y));
        arr.add(d(vec.z));
        return arr;
    }

    public static JsonObject itemStack(ItemStack stack) {
        JsonObject obj = new JsonObject();
        obj.addProperty("empty", stack.isEmpty());
        obj.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        obj.addProperty("count", stack.getCount());
        obj.addProperty("damage", stack.getDamageValue());
        CompoundTag saved = new CompoundTag();
        if (!stack.isEmpty()) {
            stack.save(saved);
        }
        obj.add("nbt", toJson(saved));
        return obj;
    }

    public static JsonObject blockState(BlockPos pos, BlockState state, BlockEntity blockEntity) {
        JsonObject obj = new JsonObject();
        obj.add("pos", pos(pos));
        obj.addProperty("block", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        obj.addProperty("state", state.toString());
        if (blockEntity != null) {
            obj.add("nbt", toJson(blockEntity.saveWithFullMetadata()));
        } else {
            obj.add("nbt", JsonNull.INSTANCE);
        }
        return obj;
    }

    public static JsonObject entitySnapshot(Entity entity) {
        JsonObject obj = new JsonObject();
        obj.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        obj.addProperty("uuid", entity.getUUID().toString());
        obj.addProperty("alive", entity.isAlive());
        obj.addProperty("removed", entity.isRemoved());
        obj.add("pos", vec3(entity.position()));
        obj.add("motion", vec3(entity.getDeltaMovement()));
        if (entity instanceof LivingEntity living) {
            obj.addProperty("health", f(living.getHealth()));
            obj.addProperty("absorption", f(living.getAbsorptionAmount()));
            obj.addProperty("hurtTime", living.hurtTime);
        }
        CompoundTag nbt = new CompoundTag();
        entity.saveWithoutId(nbt);
        obj.add("nbt", toJson(nbt));
        return obj;
    }

    public static JsonObject fromMap(Map<String, Object> map) {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, Object> e : map.entrySet()) {
            Object v = e.getValue();
            if (v == null) {
                obj.add(e.getKey(), JsonNull.INSTANCE);
            } else if (v instanceof Boolean b) {
                obj.addProperty(e.getKey(), b);
            } else if (v instanceof Integer i) {
                obj.addProperty(e.getKey(), i);
            } else if (v instanceof Long l) {
                obj.addProperty(e.getKey(), l);
            } else if (v instanceof Float fl) {
                obj.addProperty(e.getKey(), f(fl));
            } else if (v instanceof Double db) {
                obj.addProperty(e.getKey(), d(db));
            } else if (v instanceof JsonElement je) {
                obj.add(e.getKey(), je);
            } else {
                obj.addProperty(e.getKey(), String.valueOf(v));
            }
        }
        return obj;
    }
}
