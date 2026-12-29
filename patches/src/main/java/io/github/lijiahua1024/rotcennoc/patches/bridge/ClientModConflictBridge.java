package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Bridge for Forge extension interface methods used by Task 22 client conflict mixins.
 * Forge classes are not on the patches compile classpath, so calls go through MethodHandles.
 */
public final class ClientModConflictBridge {
    private static volatile MethodHandle onDataPacket;
    private static volatile MethodHandle getDefaultKeyModifier;
    private static volatile MethodHandle setKeyModifierAndCode;
    private static volatile MethodHandle renderBlockOverlay;
    private static volatile MethodHandle renderWaterOverlay;
    private static volatile MethodHandle renderFireOverlay;
    private static volatile Object blockOverlayType;
    private static volatile MethodHandle getBlockModelTexture;
    private static volatile MethodHandle getEyeInFluidType;
    private static volatile MethodHandle fluidTypeIsAir;
    private static volatile MethodHandle clientFluidExtensionsOf;
    private static volatile MethodHandle renderFluidOverlay;

    private ClientModConflictBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client mod conflict bridge invocation failed", t);
    }

    public static void onDataPacket(BlockEntity blockEntity, Connection connection, ClientboundBlockEntityDataPacket packet) {
        try {
            MethodHandle mh = onDataPacket;
            if (mh == null) {
                Class<?> ext = Class.forName("net.minecraftforge.common.extensions.IForgeBlockEntity");
                Method m = ext.getMethod("onDataPacket", Connection.class, ClientboundBlockEntityDataPacket.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Connection.class, ClientboundBlockEntityDataPacket.class));
                onDataPacket = mh;
            }
            mh.invokeExact((Object) blockEntity, connection, packet);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void resetKeyMappingToDefault(KeyMapping keyMapping) {
        try {
            MethodHandle getter = getDefaultKeyModifier;
            Class<?> ext = Class.forName("net.minecraftforge.client.extensions.IForgeKeyMapping");
            if (getter == null) {
                Method m = ext.getMethod("getDefaultKeyModifier");
                getter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                getDefaultKeyModifier = getter;
            }
            Object modifier = (Object) getter.invokeExact((Object) keyMapping);
            MethodHandle setter = setKeyModifierAndCode;
            if (setter == null) {
                Class<?> modifierCls = Class.forName("net.minecraftforge.client.settings.KeyModifier");
                Method m = ext.getMethod("setKeyModifierAndCode", modifierCls, InputConstants.Key.class);
                setter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Object.class, InputConstants.Key.class));
                setKeyModifierAndCode = setter;
            }
            setter.invokeExact((Object) keyMapping, modifier, keyMapping.getDefaultKey());
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderBlockOverlay(Player player, PoseStack poseStack, BlockState state, BlockPos pos) {
        try {
            MethodHandle mh = renderBlockOverlay;
            Object type = blockOverlayType;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> overlayCls = Class.forName("net.minecraftforge.client.event.RenderBlockScreenEffectEvent$OverlayType");
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object blockType = Enum.valueOf((Class<Enum>) overlayCls, "BLOCK");
                Method m = hooks.getMethod("renderBlockOverlay", Player.class, PoseStack.class, overlayCls, BlockState.class, BlockPos.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Player.class, PoseStack.class, Object.class, BlockState.class, BlockPos.class));
                blockOverlayType = blockType;
                renderBlockOverlay = mh;
                type = blockType;
            }
            return (boolean) mh.invokeExact(player, poseStack, type, state, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static TextureAtlasSprite getBlockModelTexture(Minecraft mc, BlockState state, BlockPos pos) {
        try {
            BlockModelShaper shaper = mc.getBlockRenderer().getBlockModelShaper();
            MethodHandle mh = getBlockModelTexture;
            if (mh == null) {
                Method m = BlockModelShaper.class.getMethod("getTexture", BlockState.class, Level.class, BlockPos.class);
                mh = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(TextureAtlasSprite.class, Object.class, BlockState.class, Level.class, BlockPos.class));
                getBlockModelTexture = mh;
            }
            return (TextureAtlasSprite) mh.invokeExact((Object) shaper, state, (Level) mc.level, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderWaterOverlay(Player player, PoseStack poseStack) {
        try {
            MethodHandle mh = renderWaterOverlay;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("renderWaterOverlay", Player.class, PoseStack.class);
                mh = MethodHandles.publicLookup().unreflect(m);
                renderWaterOverlay = mh;
            }
            return (boolean) mh.invokeExact(player, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean renderFireOverlay(Player player, PoseStack poseStack) {
        try {
            MethodHandle mh = renderFireOverlay;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Method m = hooks.getMethod("renderFireOverlay", Player.class, PoseStack.class);
                mh = MethodHandles.publicLookup().unreflect(m);
                renderFireOverlay = mh;
            }
            return (boolean) mh.invokeExact(player, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderCustomFluidOverlay(Minecraft mc, Player player, PoseStack poseStack) {
        try {
            MethodHandle eyeGetter = getEyeInFluidType;
            if (eyeGetter == null) {
                Class<?> ext = Class.forName("net.minecraftforge.common.extensions.IForgeEntity");
                Method m = ext.getMethod("getEyeInFluidType");
                eyeGetter = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                getEyeInFluidType = eyeGetter;
            }
            Object fluidType = (Object) eyeGetter.invokeExact((Object) player);
            MethodHandle isAir = fluidTypeIsAir;
            if (isAir == null) {
                Class<?> ftCls = Class.forName("net.minecraftforge.fluids.FluidType");
                Method m = ftCls.getMethod("isAir");
                isAir = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(boolean.class, Object.class));
                fluidTypeIsAir = isAir;
            }
            if ((boolean) isAir.invokeExact(fluidType)) {
                return;
            }
            MethodHandle of = clientFluidExtensionsOf;
            if (of == null) {
                Class<?> ftCls = Class.forName("net.minecraftforge.fluids.FluidType");
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions");
                Method m = extCls.getMethod("of", ftCls);
                of = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(Object.class, Object.class));
                clientFluidExtensionsOf = of;
            }
            Object extensions = (Object) of.invokeExact(fluidType);
            MethodHandle render = renderFluidOverlay;
            if (render == null) {
                Class<?> extCls = Class.forName("net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions");
                Method m = extCls.getMethod("renderOverlay", Minecraft.class, PoseStack.class);
                render = MethodHandles.publicLookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, Object.class, Minecraft.class, PoseStack.class));
                renderFluidOverlay = render;
            }
            render.invokeExact(extensions, mc, poseStack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
