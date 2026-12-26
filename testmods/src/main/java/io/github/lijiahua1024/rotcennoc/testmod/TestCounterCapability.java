package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;
import net.minecraftforge.common.util.LazyOptional;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class TestCounterCapability {
    public static final Capability<ITestCounter> CAPABILITY = CapabilityManager.get(new CapabilityToken<>() {
    });

    private TestCounterCapability() {
    }

    public interface ITestCounter {
        int getValue();

        void setValue(int value);

        void add(int delta);
    }

    public static final class Impl implements ITestCounter {
        private int value;

        public Impl(int initial) {
            this.value = initial;
        }

        @Override
        public int getValue() {
            return value;
        }

        @Override
        public void setValue(int value) {
            this.value = value;
        }

        @Override
        public void add(int delta) {
            this.value += delta;
        }
    }

    public static final class Provider implements ICapabilitySerializable<CompoundTag> {
        private final Impl backend;
        private final LazyOptional<ITestCounter> holder;

        public Provider(int initialValue) {
            this.backend = new Impl(initialValue);
            this.holder = LazyOptional.of(() -> this.backend);
        }

        @Override
        public @NotNull <T> LazyOptional<T> getCapability(@NotNull Capability<T> cap, @Nullable Direction side) {
            return CAPABILITY.orEmpty(cap, holder);
        }

        @Override
        public CompoundTag serializeNBT() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("counter", backend.getValue());
            return tag;
        }

        @Override
        public void deserializeNBT(CompoundTag nbt) {
            if (nbt != null && nbt.getBoolean("throw_on_load")) {
                throw new IllegalStateException("verifier_cap_load_boom");
            }
            if (nbt != null && nbt.contains("counter")) {
                backend.setValue(nbt.getInt("counter"));
            }
        }

        public void invalidate() {
            holder.invalidate();
        }
    }
}
