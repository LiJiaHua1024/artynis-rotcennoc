package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.SocketAddress;

/**
 * Task 23 playerlist group bridge: invokes Forge's DualStackUtils, NetworkHooks registry sync,
 * OnDatapackSyncEvent post and ForgeEventFactory.firePlayerLoggedIn via reflection.
 */
public final class PlayerListBridge {
    private static volatile Method getAddressString;
    private static volatile Method sendMCRegistryPackets;
    private static volatile Constructor<?> datapackEventCtor;
    private static volatile Object eventBus;
    private static volatile Method postMethod;
    private static volatile Method firePlayerLoggedIn;

    private PlayerListBridge() {
    }

    public static String getAddressString(SocketAddress address) {
        try {
            Method m = getAddressString;
            if (m == null) {
                Class<?> cls = Class.forName("net.minecraftforge.network.DualStackUtils");
                m = cls.getMethod("getAddressString", SocketAddress.class);
                getAddressString = m;
            }
            return (String) m.invoke(null, address);
        } catch (Throwable t) {
            throw unwrap("Failed to invoke DualStackUtils#getAddressString", t);
        }
    }

    public static void sendMCRegistryPackets(Connection connection, String direction) {
        try {
            Method m = sendMCRegistryPackets;
            if (m == null) {
                Class<?> cls = Class.forName("net.minecraftforge.network.NetworkHooks");
                m = cls.getMethod("sendMCRegistryPackets", Connection.class, String.class);
                sendMCRegistryPackets = m;
            }
            m.invoke(null, connection, direction);
        } catch (Throwable t) {
            throw unwrap("Failed to invoke NetworkHooks#sendMCRegistryPackets", t);
        }
    }

    public static void postOnDatapackSync(PlayerList playerList, ServerPlayer player) {
        try {
            if (datapackEventCtor == null) {
                Class<?> eventCls = Class.forName("net.minecraftforge.event.OnDatapackSyncEvent");
                Constructor<?> ctor = eventCls.getConstructor(PlayerList.class, ServerPlayer.class);
                Object bus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                Method post = busCls.getMethod("post", baseEventCls);
                datapackEventCtor = ctor;
                eventBus = bus;
                postMethod = post;
            }
            Object event = datapackEventCtor.newInstance(playerList, player);
            postMethod.invoke(eventBus, event);
        } catch (Throwable t) {
            throw unwrap("Failed to post OnDatapackSyncEvent", t);
        }
    }

    public static void firePlayerLoggedIn(ServerPlayer player) {
        try {
            Method m = firePlayerLoggedIn;
            if (m == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                m = cls.getMethod("firePlayerLoggedIn", Player.class);
                firePlayerLoggedIn = m;
            }
            m.invoke(null, player);
        } catch (Throwable t) {
            throw unwrap("Failed to invoke ForgeEventFactory#firePlayerLoggedIn", t);
        }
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
