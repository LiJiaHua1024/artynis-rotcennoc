package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Task 23 entityfluid group bridge: replicates Forge's predicate-based
 * Entity.updateFluidHeightAndDoFluidPushing while the vanilla method body stays in place
 * for lithium's injection anchor.
 */
public final class EntityFluidBridge {
    private static final ThreadLocal<Boolean> LAST_RESULT = new ThreadLocal<>();
    private static volatile Method getFluidTypeMethod;
    private static volatile Method isAirMethod;
    private static volatile Method canPushEntityMethod;
    private static volatile Method motionScaleMethod;
    private static volatile Method setFluidTypeHeightMethod;
    private static volatile Method getFluidTypeHeightMethod;
    private static volatile Object waterType;
    private static volatile Object lavaType;
    private static volatile boolean initialized;

    private EntityFluidBridge() {
    }

    private static final class FluidCalcs {
        double height;
        Vec3 direction = Vec3.ZERO;
        int count;
    }

    private static void ensureReflection() throws Exception {
        if (initialized) {
            return;
        }
        Class<?> fluidTypeCls = Class.forName("net.minecraftforge.fluids.FluidType");
        getFluidTypeMethod = FluidState.class.getMethod("getFluidType");
        isAirMethod = fluidTypeCls.getMethod("isAir");
        canPushEntityMethod = fluidTypeCls.getMethod("canPushEntity", Entity.class);
        motionScaleMethod = fluidTypeCls.getMethod("motionScale", Entity.class);
        setFluidTypeHeightMethod = Entity.class.getDeclaredMethod("setFluidTypeHeight", fluidTypeCls, double.class);
        setFluidTypeHeightMethod.setAccessible(true);
        getFluidTypeHeightMethod = Entity.class.getMethod("getFluidTypeHeight", fluidTypeCls);
        Class<?> forgeMod = Class.forName("net.minecraftforge.common.ForgeMod");
        Field waterField = forgeMod.getField("WATER_TYPE");
        Field lavaField = forgeMod.getField("LAVA_TYPE");
        Object waterRegistryObject = waterField.get(null);
        Object lavaRegistryObject = lavaField.get(null);
        waterType = waterRegistryObject.getClass().getMethod("get").invoke(waterRegistryObject);
        lavaType = lavaRegistryObject.getClass().getMethod("get").invoke(lavaRegistryObject);
        initialized = true;
    }

    public static void begin(Entity entity, Level level, TagKey<Fluid> tag) {
        try {
            ensureReflection();
            update(entity, level, state -> true);
            boolean result;
            if (tag == FluidTags.WATER) {
                result = ((double) getFluidTypeHeightMethod.invoke(entity, waterType)) > 0.0D;
            } else if (tag == FluidTags.LAVA) {
                result = ((double) getFluidTypeHeightMethod.invoke(entity, lavaType)) > 0.0D;
            } else {
                result = false;
            }
            LAST_RESULT.set(result);
        } catch (Throwable t) {
            throw unwrap("Failed to run Forge updateFluidHeightAndDoFluidPushing", t);
        }
    }

    private static void update(Entity entity, Level level, Predicate<FluidState> shouldUpdate) throws Exception {
        if (entity.isSpectator() || level == null) {
            return;
        }
        AABB unloadedBox = entity.getBoundingBox().inflate(1.0D);
        int uMinX = Mth.floor(unloadedBox.minX);
        int uMaxX = Mth.ceil(unloadedBox.maxX);
        int uMinZ = Mth.floor(unloadedBox.minZ);
        int uMaxZ = Mth.ceil(unloadedBox.maxZ);
        if (!level.hasChunksAt(uMinX, uMinZ, uMaxX, uMaxZ)) {
            return;
        }
        AABB aabb = entity.getBoundingBox().deflate(0.001D);
        int minX = Mth.floor(aabb.minX);
        int maxX = Mth.ceil(aabb.maxX);
        int minY = Mth.floor(aabb.minY);
        int maxY = Mth.ceil(aabb.maxY);
        int minZ = Mth.floor(aabb.minZ);
        int maxZ = Mth.ceil(aabb.maxZ);
        Map<Object, FluidCalcs> calcs = null;
        double maxHeight = 0.0D;
        for (int x = minX; x < maxX; ++x) {
            for (int y = minY; y < maxY; ++y) {
                for (int z = minZ; z < maxZ; ++z) {
                    BlockPos pos = new BlockPos(x, y, z);
                    FluidState state = level.getFluidState(pos);
                    Object fluidType = getFluidTypeMethod.invoke(state);
                    if ((boolean) isAirMethod.invoke(fluidType) || !shouldUpdate.test(state)) {
                        continue;
                    }
                    double top = (double) ((float) y + state.getHeight(level, pos));
                    if (top < aabb.minY) {
                        continue;
                    }
                    if (calcs == null) {
                        calcs = new LinkedHashMap<>();
                    }
                    FluidCalcs interim = calcs.get(fluidType);
                    if (interim == null) {
                        interim = new FluidCalcs();
                        calcs.put(fluidType, interim);
                    }
                    maxHeight = Math.max(interim.height, top - aabb.minY);
                    interim.height = maxHeight;
                    boolean pushed = entity.isPushedByFluid()
                            && (boolean) canPushEntityMethod.invoke(fluidType, entity);
                    if (pushed) {
                        Vec3 flow = state.getFlow(level, pos);
                        if (maxHeight < 0.4D) {
                            flow = flow.scale(maxHeight);
                        }
                        interim.direction = interim.direction.add(flow);
                        interim.count++;
                    }
                }
            }
        }
        if (calcs == null) {
            return;
        }
        for (Map.Entry<Object, FluidCalcs> entry : calcs.entrySet()) {
            Object fluidType = entry.getKey();
            FluidCalcs interim = entry.getValue();
            Vec3 vec3 = interim.direction;
            int count = interim.count;
            if (vec3.length() > 0.0D) {
                if (count > 0) {
                    vec3 = vec3.scale(1.0D / (double) count);
                }
                if (!(entity instanceof Player)) {
                    vec3 = vec3.normalize();
                }
                double scale = (double) motionScaleMethod.invoke(fluidType, entity);
                vec3 = vec3.scale(scale * 1.0D);
                double epsilon = 0.003D;
                Vec3 motion = entity.getDeltaMovement();
                if (Math.abs(motion.x) < epsilon && Math.abs(motion.z) < epsilon
                        && vec3.length() < 0.0045000000000000005D) {
                    vec3 = vec3.normalize().scale(0.0045000000000000005D);
                }
                entity.setDeltaMovement(motion.add(vec3));
            }
            setFluidTypeHeightMethod.invoke(entity, fluidType, interim.height);
        }
    }

    public static boolean takeResult(boolean fallback) {
        Boolean result = LAST_RESULT.get();
        LAST_RESULT.remove();
        return result != null ? result : fallback;
    }

    private static RuntimeException unwrap(String message, Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        Throwable cause = t.getCause() != null ? t.getCause() : t;
        if (cause instanceof RuntimeException re) {
            return re;
        }
        if (cause instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(message, cause);
    }
}
