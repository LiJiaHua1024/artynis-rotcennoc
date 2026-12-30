package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 player_speed group bridge: invokes Forge's
 * {@code ForgeEventFactory#getBreakSpeed(Player, BlockState, float, BlockPos)}.
 */
public final class BreakSpeedBridge {
    private static volatile MethodHandle getBreakSpeed;

    private BreakSpeedBridge() {
    }

    public static float getBreakSpeed(Player player, BlockState state, float original, BlockPos pos) {
        try {
            MethodHandle mh = getBreakSpeed;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "getBreakSpeed",
                        MethodType.methodType(float.class, Player.class, BlockState.class, float.class, BlockPos.class));
                getBreakSpeed = mh;
            }
            return (float) mh.invokeExact(player, state, original, pos);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeEventFactory#getBreakSpeed", t);
        }
    }
}
