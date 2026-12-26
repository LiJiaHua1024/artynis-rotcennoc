package net.minecraftforge.common.capabilities;

import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.common.util.LazyOptional;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/** Probe stub for Forge CapabilityProvider<B> (used by S3). */
public abstract class CapabilityProvider<B extends CapabilityProvider<B>> implements ICapabilityProvider {
    private final Class<B> baseClass;
    private final boolean isLazy;
    private boolean initialized;
    private CompoundTag storedCapNbt;

    protected CapabilityProvider(Class<B> baseClass) {
        this(baseClass, false);
    }

    protected CapabilityProvider(Class<B> baseClass, boolean isLazy) {
        this.baseClass = baseClass;
        this.isLazy = isLazy;
        this.initialized = true;
        if (PilotProbeState.s3TrackEnabled) {
            PilotProbeState.s3CtorSuperCalls++;
        }
    }

    public boolean pilotIsInitialized() {
        return this.initialized && this.baseClass != null;
    }

    public boolean pilotIsLazy() {
        return this.isLazy;
    }

    protected final void gatherCapabilities() {
        gatherCapabilities(null);
    }

    protected final void gatherCapabilities(@Nullable Supplier<ICapabilityProvider> parent) {
        if (PilotProbeState.s3TrackEnabled) {
            PilotProbeState.s3GatherCapCalls++;
        }
    }

    @Nullable
    protected final CompoundTag serializeCaps() {
        return this.storedCapNbt == null ? null : this.storedCapNbt.copy();
    }

    protected final void deserializeCaps(CompoundTag tag) {
        this.storedCapNbt = tag == null ? null : tag.copy();
    }

    public final boolean areCapsCompatible(CapabilityProvider<B> other) {
        if (other == null) return false;
        CompoundTag a = this.serializeCaps();
        CompoundTag b = other.serializeCaps();
        if (a == null || a.isEmpty()) return b == null || b.isEmpty();
        return a.equals(b);
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> cap, @Nullable Direction side) {
        return LazyOptional.empty();
    }
}
