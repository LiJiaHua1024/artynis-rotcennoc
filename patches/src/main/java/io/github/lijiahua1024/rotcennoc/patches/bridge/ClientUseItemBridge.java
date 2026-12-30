package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.client.KeyMapping;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for Minecraft#startUseItem (m_91277_) Forge hooks.
 */
public final class ClientUseItemBridge {
    private static volatile MethodHandle onClickInput;
    private static volatile MethodHandle eventIsCanceled;
    private static volatile MethodHandle eventShouldSwingHand;
    private static volatile MethodHandle onEmptyClick;

    private ClientUseItemBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client use-item bridge invocation failed", t);
    }

    public static Object onClickInput(int button, KeyMapping keyMapping, InteractionHand hand) {
        try {
            MethodHandle mh = onClickInput;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                Class<?> evtCls = Class.forName("net.minecraftforge.client.event.InputEvent$InteractionKeyMappingTriggered");
                mh = MethodHandles.publicLookup().findStatic(
                                hooksCls, "onClickInput",
                                MethodType.methodType(evtCls, int.class, KeyMapping.class, InteractionHand.class))
                        .asType(MethodType.methodType(Object.class, int.class, KeyMapping.class, InteractionHand.class));
                onClickInput = mh;
            }
            return mh.invokeExact(button, keyMapping, hand);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isCanceled(Object clickInputEvent) {
        if (clickInputEvent == null) {
            return false;
        }
        try {
            MethodHandle mh = eventIsCanceled;
            if (mh == null) {
                Class<?> eventBaseCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                mh = MethodHandles.publicLookup().findVirtual(
                                eventBaseCls, "isCanceled",
                                MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                eventIsCanceled = mh;
            }
            return (boolean) mh.invokeExact(clickInputEvent);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean shouldSwingHand(Object clickInputEvent) {
        if (clickInputEvent == null) {
            return true;
        }
        try {
            MethodHandle mh = eventShouldSwingHand;
            if (mh == null) {
                Class<?> evtCls = Class.forName("net.minecraftforge.client.event.InputEvent$InteractionKeyMappingTriggered");
                mh = MethodHandles.publicLookup().findVirtual(
                                evtCls, "shouldSwingHand",
                                MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                eventShouldSwingHand = mh;
            }
            return (boolean) mh.invokeExact(clickInputEvent);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onEmptyClick(Player player, InteractionHand hand) {
        try {
            MethodHandle mh = onEmptyClick;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "onEmptyClick",
                        MethodType.methodType(void.class, Player.class, InteractionHand.class));
                onEmptyClick = mh;
            }
            mh.invokeExact(player, hand);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
