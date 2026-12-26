package dev.artynis.pilot.insert.mixin;

import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pure-Mixin fallback attempt for S3 after direct `extends CapabilityProvider<ItemStack>`
 * is rejected by Mixin hierarchy validation ("Superclass ... was not found in the hierarchy of target class").
 * Mixin can only implement interfaces and inject into existing constructors; it cannot change
 * superName to CapabilityProvider nor add the Forge 3-arg constructor ItemStack(ItemLike, int, CompoundTag).
 */
@Mixin(ItemStack.class)
public abstract class S3ItemStackInsertMixin implements ICapabilityProvider {
    @Unique
    private CompoundTag pilot$capNbt;

    // Mixin strips constructors from mixin classes, so this will NOT exist on ItemStack at runtime
    public S3ItemStackInsertMixin(ItemLike item, int count, @Nullable CompoundTag capNbt) {
        this.pilot$capNbt = capNbt;
    }

    @Inject(method = "<init>(Lnet/minecraft/world/level/ItemLike;I)V", at = @At("TAIL"))
    private void pilot$afterItemCtor(ItemLike item, int count, CallbackInfo ci) {
        if (PilotProbeState.s3TrackEnabled) {
            PilotProbeState.s3GatherCapCalls++;
        }
    }

    @Inject(method = "<init>(Lnet/minecraft/nbt/CompoundTag;)V", at = @At("TAIL"))
    private void pilot$afterTagCtor(CompoundTag tag, CallbackInfo ci) {
        if (PilotProbeState.s3TrackEnabled) {
            PilotProbeState.s3GatherCapCalls++;
        }
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> cap, @Nullable net.minecraft.core.Direction side) {
        return LazyOptional.empty();
    }
}
