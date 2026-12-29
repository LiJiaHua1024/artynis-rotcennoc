package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for LiquidBlockRenderer#tesselate (m_234369_) Forge hooks,
 * preserving Fabric mod FluidRenderHandlers (D31) while applying Forge fluid sprites,
 * 32-bit ARGB tint color/alpha, and shouldDisplayFluidOverlay for Forge/vanilla fluids.
 */
public final class ClientLiquidRenderBridge {
    private static final String FABRIC_DEFAULT_HANDLER_PREFIX =
            "net.fabricmc.fabric.impl.client.rendering.fluid.FluidRenderHandlerRegistryImpl$";

    private static volatile MethodHandle getFluidSprites;
    private static volatile MethodHandle fluidExtOf;
    private static volatile MethodHandle fluidExtGetTintColor;
    private static volatile MethodHandle shouldDisplayFluidOverlay;

    private ClientLiquidRenderBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client liquid-render bridge invocation failed", t);
    }

    /**
     * Returns true when a Fabric mod has explicitly registered a custom FluidRenderHandler
     * for this fluid (excluding Fabric API's built-in vanilla water/lava wrapper handlers).
     */
    public static boolean hasFabricModFluidHandler(FluidState fluidState) {
        FluidRenderHandler handler = FluidRenderHandlerRegistry.INSTANCE.get(fluidState.getType());
        return handler != null && !handler.getClass().getName().startsWith(FABRIC_DEFAULT_HANDLER_PREFIX);
    }

    public static TextureAtlasSprite[] getFluidSprites(BlockAndTintGetter level, BlockPos pos, FluidState fluidState) {
        try {
            MethodHandle mh = getFluidSprites;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "getFluidSprites",
                        MethodType.methodType(TextureAtlasSprite[].class, BlockAndTintGetter.class,
                                BlockPos.class, FluidState.class));
                getFluidSprites = mh;
            }
            return (TextureAtlasSprite[]) mh.invokeExact(level, pos, fluidState);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static int getTintColor(FluidState fluidState, BlockAndTintGetter level, BlockPos pos) {
        try {
            MethodHandle ofMh = fluidExtOf;
            MethodHandle tintMh = fluidExtGetTintColor;
            if (ofMh == null || tintMh == null) {
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                ofMh = lookup.findStatic(extCls, "of", MethodType.methodType(extCls, FluidState.class))
                        .asType(MethodType.methodType(Object.class, FluidState.class));
                tintMh = lookup.findVirtual(
                                extCls, "getTintColor",
                                MethodType.methodType(int.class, FluidState.class, BlockAndTintGetter.class, BlockPos.class))
                        .asType(MethodType.methodType(int.class, Object.class, FluidState.class, BlockAndTintGetter.class, BlockPos.class));
                fluidExtOf = ofMh;
                fluidExtGetTintColor = tintMh;
            }
            Object ext = ofMh.invokeExact(fluidState);
            return (int) tintMh.invokeExact(ext, fluidState, level, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean shouldDisplayFluidOverlay(
            BlockState neighborState, BlockAndTintGetter level, BlockPos neighborPos, FluidState fluidState) {
        try {
            MethodHandle mh = shouldDisplayFluidOverlay;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "shouldDisplayFluidOverlay",
                        MethodType.methodType(boolean.class, BlockAndTintGetter.class, BlockPos.class, FluidState.class));
                shouldDisplayFluidOverlay = mh;
            }
            return (boolean) mh.invokeExact(neighborState, level, neighborPos, fluidState);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
