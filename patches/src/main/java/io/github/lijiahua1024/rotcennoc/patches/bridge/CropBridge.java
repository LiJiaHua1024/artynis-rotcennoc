package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 crop group bridge: invokes the Forge-added BlockState#canSustainPlant and
 * BlockState#isFertile hooks used by CropBlock#getGrowthSpeed.
 */
public final class CropBridge {
    private static volatile MethodHandle canSustainPlant;
    private static volatile MethodHandle isFertile;

    private CropBridge() {
    }

    public static boolean canSustainPlant(BlockState state, BlockGetter level, BlockPos pos, Direction facing, Block cropBlock) {
        try {
            MethodHandle mh = canSustainPlant;
            if (mh == null) {
                Class<?> plantable = Class.forName("net.minecraftforge.common.IPlantable");
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "canSustainPlant",
                        MethodType.methodType(boolean.class, BlockGetter.class, BlockPos.class, Direction.class, plantable));
                canSustainPlant = mh;
            }
            return (boolean) mh.invokeWithArguments(state, level, pos, facing, cropBlock);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke BlockState#canSustainPlant");
        }
    }

    public static boolean isFertile(BlockState state, BlockGetter level, BlockPos pos) {
        try {
            MethodHandle mh = isFertile;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "isFertile",
                        MethodType.methodType(boolean.class, BlockGetter.class, BlockPos.class));
                isFertile = mh;
            }
            return (boolean) mh.invokeExact(state, level, pos);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke BlockState#isFertile");
        }
    }

    private static RuntimeException fail(Throwable t, String message) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(message, t);
    }
}
