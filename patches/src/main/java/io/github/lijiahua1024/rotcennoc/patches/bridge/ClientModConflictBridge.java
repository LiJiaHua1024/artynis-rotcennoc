package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;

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
}
