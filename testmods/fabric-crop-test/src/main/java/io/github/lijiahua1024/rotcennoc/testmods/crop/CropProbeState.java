package io.github.lijiahua1024.rotcennoc.testmods.crop;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class CropProbeState {
    public static int captureCalls = 0;
    public static int modifyCalls = 0;

    private CropProbeState() {
    }

    public static void reset() {
        captureCalls = 0;
        modifyCalls = 0;
    }

    public static final class ProbeBlock extends Block {
        private final boolean sustain;
        private final boolean fertile;

        public ProbeBlock(boolean sustain, boolean fertile) {
            super(BlockBehaviour.Properties.of());
            this.sustain = sustain;
            this.fertile = fertile;
        }

        public boolean artynis$sustain() {
            return sustain;
        }

        public boolean artynis$fertile() {
            return fertile;
        }
    }
}
