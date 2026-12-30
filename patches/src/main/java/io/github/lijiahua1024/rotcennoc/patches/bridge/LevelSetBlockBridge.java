package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Task 23 levelsetblock group bridge: applies Forge's captureBlockSnapshots handling and
 * BlockState.onBlockStateChange hook without compiling against Forge classes.
 */
public final class LevelSetBlockBridge {
    private static volatile Field captureField;
    private static volatile Field capturedListField;
    private static volatile Method snapshotCreate;
    private static volatile Method blockStateOnBlockStateChange;

    private LevelSetBlockBridge() {
    }

    public static boolean isCapturing(Level level) {
        try {
            Field f = captureField;
            if (f == null) {
                f = Level.class.getDeclaredField("captureBlockSnapshots");
                f.setAccessible(true);
                captureField = f;
            }
            return f.getBoolean(level) && !level.isClientSide;
        } catch (Throwable t) {
            throw unwrap("Failed to read Level.captureBlockSnapshots", t);
        }
    }

    @SuppressWarnings("unchecked")
    public static boolean capturedSetBlock(Level level, BlockPos pos, BlockState state, int flags, int maxUpdateDepth) {
        try {
            BlockPos immutable = pos.immutable();
            Field cf = captureField;
            Field lf = capturedListField;
            if (cf == null || lf == null) {
                cf = Level.class.getDeclaredField("captureBlockSnapshots");
                cf.setAccessible(true);
                lf = Level.class.getDeclaredField("capturedBlockSnapshots");
                lf.setAccessible(true);
                captureField = cf;
                capturedListField = lf;
            }
            Method create = snapshotCreate;
            if (create == null) {
                Class<?> bs = Class.forName("net.minecraftforge.common.util.BlockSnapshot");
                create = bs.getMethod("create", ResourceKey.class, LevelAccessor.class, BlockPos.class, int.class);
                snapshotCreate = create;
            }
            Object snapshot = create.invoke(null, level.dimension(), level, immutable, flags);
            List<Object> snapshots = (List<Object>) lf.get(level);
            snapshots.add(snapshot);
            LevelChunk chunk = level.getChunkAt(immutable);
            BlockState old = chunk.setBlockState(immutable, state, (flags & 64) != 0);
            if (old == null) {
                snapshots.remove(snapshot);
                return false;
            }
            return true;
        } catch (Throwable t) {
            throw unwrap("Failed to run captured Level.setBlock", t);
        }
    }

    public static void blockStateOnBlockStateChange(BlockState newState, Level level, BlockPos pos, BlockState oldState) {
        try {
            Method m = blockStateOnBlockStateChange;
            if (m == null) {
                Class<?> iface = Class.forName("net.minecraftforge.common.extensions.IForgeBlockState");
                m = iface.getMethod("onBlockStateChange", LevelReader.class, BlockPos.class, BlockState.class);
                m.setAccessible(true);
                blockStateOnBlockStateChange = m;
            }
            m.invoke(newState, level, pos, oldState);
        } catch (Throwable t) {
            throw unwrap("Failed to invoke BlockState.onBlockStateChange", t);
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
