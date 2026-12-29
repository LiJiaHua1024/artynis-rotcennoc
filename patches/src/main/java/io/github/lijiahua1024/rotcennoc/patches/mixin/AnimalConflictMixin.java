package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.BreedingBridge;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.animal.Animal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 animal group (Animal#m_27563_ / spawnChildFromBreeding) conflict patch:
 * Keeps vanilla bytecode so puzzles-lib's {@code @ModifyVariable(method="spawnChildFromBreeding",
 * at=@At("STORE"))} injection still applies, while posting Forge's {@code BabyEntitySpawnEvent},
 * using {@code event.getChild()} and resetting both parents on cancellation.
 */
@Mixin(value = Animal.class, priority = 1500)
public abstract class AnimalConflictMixin {
    @Unique
    private static final ThreadLocal<Boolean> ARTYNIS_BABY_SPAWN_CANCELED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @ModifyExpressionValue(
            method = "spawnChildFromBreeding(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/animal/Animal;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/animal/Animal;getBreedOffspring(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/animal/Animal;)Lnet/minecraft/world/entity/AgeableMob;"
            )
    )
    private AgeableMob artynis$postBabyEntitySpawn(
            AgeableMob original,
            @Local(argsOnly = true) ServerLevel serverLevel,
            @Local(argsOnly = true) Animal partner) {
        ARTYNIS_BABY_SPAWN_CANCELED.set(Boolean.FALSE);
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        Animal self = (Animal) (Object) this;
        boolean[] canceled = new boolean[1];
        AgeableMob child = BreedingBridge.postBabyEntitySpawn(self, partner, original, canceled);
        if (canceled[0]) {
            ARTYNIS_BABY_SPAWN_CANCELED.set(Boolean.TRUE);
            return null;
        }
        return child;
    }

    @Inject(
            method = "spawnChildFromBreeding(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/animal/Animal;)V",
            at = @At("RETURN")
    )
    private void artynis$applyCanceledReset(ServerLevel serverLevel, Animal partner, CallbackInfo ci) {
        if (Boolean.TRUE.equals(ARTYNIS_BABY_SPAWN_CANCELED.get())) {
            ARTYNIS_BABY_SPAWN_CANCELED.set(Boolean.FALSE);
            Animal self = (Animal) (Object) this;
            self.setAge(6000);
            partner.setAge(6000);
            self.resetLove();
            partner.resetLove();
        }
    }
}
