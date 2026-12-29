package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for Forge render extension hooks used by conflict mixins.
 */
public final class ClientRenderBridge {
    private static volatile MethodHandle getNearestStable;
    private static volatile MethodHandle iClientBlockExtensionsOf;
    private static volatile MethodHandle areBreakingParticlesTinted;

    private ClientRenderBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client render bridge invocation failed", t);
    }

    public static Direction getNearestStable(float x, float y, float z) {
        try {
            MethodHandle mh = getNearestStable;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "getNearestStable",
                        MethodType.methodType(Direction.class, float.class, float.class, float.class));
                getNearestStable = mh;
            }
            return (Direction) mh.invokeExact(x, y, z);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean areBreakingParticlesTinted(BlockState state, ClientLevel level, BlockPos pos) {
        try {
            MethodHandle of = iClientBlockExtensionsOf;
            if (of == null) {
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientBlockExtensions");
                of = MethodHandles.publicLookup().findStatic(
                                extCls, "of",
                                MethodType.methodType(extCls, BlockState.class))
                        .asType(MethodType.methodType(Object.class, BlockState.class));
                iClientBlockExtensionsOf = of;
            }
            Object extensions = of.invokeExact(state);
            MethodHandle tinted = areBreakingParticlesTinted;
            if (tinted == null) {
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientBlockExtensions");
                tinted = MethodHandles.publicLookup().findVirtual(
                                extCls, "areBreakingParticlesTinted",
                                MethodType.methodType(boolean.class, BlockState.class, ClientLevel.class, BlockPos.class))
                        .asType(MethodType.methodType(boolean.class, Object.class, BlockState.class, ClientLevel.class, BlockPos.class));
                areBreakingParticlesTinted = tinted;
            }
            return (boolean) tinted.invokeExact(extensions, state, level, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
