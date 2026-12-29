package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidTags;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Task 23 entityfluid group bridge: calls Forge's added
 * Entity.updateFluidHeightAndDoFluidPushing() and returns the Forge tag result
 * (isInFluidType(WATER_TYPE/LAVA_TYPE)) while the vanilla method body stays in place
 * for lithium's injection anchor.
 */
public final class EntityFluidBridge {
    private static final ThreadLocal<Boolean> LAST_RESULT = new ThreadLocal<>();
    private static volatile Method updateNoArg;
    private static volatile Method getFluidTypeHeight;
    private static volatile Object waterType;
    private static volatile Object lavaType;
    private static volatile boolean initialized;

    private EntityFluidBridge() {
    }

    private static void ensureReflection() throws Exception {
        if (initialized) {
            return;
        }
        updateNoArg = Entity.class.getMethod("updateFluidHeightAndDoFluidPushing");
        Class<?> fluidTypeCls = Class.forName("net.minecraftforge.fluids.FluidType");
        getFluidTypeHeight = Entity.class.getMethod("getFluidTypeHeight", fluidTypeCls);
        Class<?> forgeMod = Class.forName("net.minecraftforge.common.ForgeMod");
        Field waterField = forgeMod.getField("WATER_TYPE");
        Field lavaField = forgeMod.getField("LAVA_TYPE");
        Object waterRegistryObject = waterField.get(null);
        Object lavaRegistryObject = lavaField.get(null);
        waterType = waterRegistryObject.getClass().getMethod("get").invoke(waterRegistryObject);
        lavaType = lavaRegistryObject.getClass().getMethod("get").invoke(lavaRegistryObject);
        initialized = true;
    }

    public static void begin(Entity entity, TagKey<Fluid> tag) {
        try {
            ensureReflection();
            updateNoArg.invoke(entity);
            boolean result;
            if (tag == FluidTags.WATER) {
                result = ((double) getFluidTypeHeight.invoke(entity, waterType)) > 0.0D;
            } else if (tag == FluidTags.LAVA) {
                result = ((double) getFluidTypeHeight.invoke(entity, lavaType)) > 0.0D;
            } else {
                result = false;
            }
            LAST_RESULT.set(result);
        } catch (Throwable t) {
            throw unwrap("Failed to run Forge updateFluidHeightAndDoFluidPushing", t);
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
