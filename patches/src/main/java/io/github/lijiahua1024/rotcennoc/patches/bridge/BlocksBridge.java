package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.PoweredRailBlock;

import java.lang.reflect.Constructor;

/**
 * Task 23 blocks group bridge: constructs PoweredRailBlock with Forge's protected
 * (Properties, boolean) constructor so powered_rail keeps isActivator=false while
 * Blocks.<clinit> stays vanilla for modernfix's cache-init redirect.
 */
public final class BlocksBridge {
    private static volatile Constructor<PoweredRailBlock> poweredRailCtor;

    private BlocksBridge() {
    }

    public static PoweredRailBlock newPoweredRail(BlockBehaviour.Properties properties) {
        try {
            Constructor<PoweredRailBlock> ctor = poweredRailCtor;
            if (ctor == null) {
                ctor = PoweredRailBlock.class.getDeclaredConstructor(BlockBehaviour.Properties.class, boolean.class);
                ctor.setAccessible(true);
                poweredRailCtor = ctor;
            }
            return ctor.newInstance(properties, true);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to construct PoweredRailBlock with Forge constructor", cause);
        }
    }
}
