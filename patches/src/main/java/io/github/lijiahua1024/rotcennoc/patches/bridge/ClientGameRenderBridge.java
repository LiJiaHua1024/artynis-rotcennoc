package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for GameRenderer#render (m_109093_) Forge GUI far-plane and screen draw hooks.
 */
public final class ClientGameRenderBridge {
    private static volatile MethodHandle getGuiFarPlane;
    private static volatile MethodHandle drawScreen;
    private static volatile Object eventBus;
    private static volatile MethodHandle eventBusPost;
    private static volatile MethodHandle renderPreCtor;
    private static volatile MethodHandle renderPostCtor;

    private ClientGameRenderBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client game-render bridge invocation failed", t);
    }

    public static float getGuiFarPlane() {
        try {
            MethodHandle mh = getGuiFarPlane;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "getGuiFarPlane",
                        MethodType.methodType(float.class));
                getGuiFarPlane = mh;
            }
            return (float) mh.invokeExact();
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void drawScreen(Screen screen, GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        try {
            MethodHandle mh = drawScreen;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "drawScreen",
                        MethodType.methodType(void.class, Screen.class, GuiGraphics.class, int.class, int.class, float.class));
                drawScreen = mh;
            }
            mh.invokeExact(screen, guiGraphics, mouseX, mouseY, partialTick);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static boolean postToForgeBus(Object event) throws Throwable {
        MethodHandle post = eventBusPost;
        if (post == null) {
            Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
            Class<?> eventBaseCls = Class.forName("net.minecraftforge.eventbus.api.Event");
            Class<?> mfCls = Class.forName("net.minecraftforge.common.MinecraftForge");
            Object bus = mfCls.getField("EVENT_BUS").get(null);
            post = MethodHandles.publicLookup().findVirtual(
                            busCls, "post",
                            MethodType.methodType(boolean.class, eventBaseCls))
                    .asType(MethodType.methodType(boolean.class, Object.class, Object.class));
            eventBus = bus;
            eventBusPost = post;
        }
        return (boolean) post.invokeExact(eventBus, event);
    }

    public static boolean postScreenRenderPre(Screen screen, GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        try {
            MethodHandle ctor = renderPreCtor;
            if (ctor == null) {
                Class<?> evtCls = Class.forName("net.minecraftforge.client.event.ScreenEvent$Render$Pre");
                ctor = MethodHandles.publicLookup().findConstructor(
                                evtCls,
                                MethodType.methodType(void.class, Screen.class, GuiGraphics.class, int.class, int.class, float.class))
                        .asType(MethodType.methodType(Object.class, Screen.class, GuiGraphics.class, int.class, int.class, float.class));
                renderPreCtor = ctor;
            }
            Object evt = ctor.invokeExact(screen, guiGraphics, mouseX, mouseY, partialTick);
            return postToForgeBus(evt);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void postScreenRenderPost(Screen screen, GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        try {
            MethodHandle ctor = renderPostCtor;
            if (ctor == null) {
                Class<?> evtCls = Class.forName("net.minecraftforge.client.event.ScreenEvent$Render$Post");
                ctor = MethodHandles.publicLookup().findConstructor(
                                evtCls,
                                MethodType.methodType(void.class, Screen.class, GuiGraphics.class, int.class, int.class, float.class))
                        .asType(MethodType.methodType(Object.class, Screen.class, GuiGraphics.class, int.class, int.class, float.class));
                renderPostCtor = ctor;
            }
            Object evt = ctor.invokeExact(screen, guiGraphics, mouseX, mouseY, partialTick);
            boolean ignored = postToForgeBus(evt);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
