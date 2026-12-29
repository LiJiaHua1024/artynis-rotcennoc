package io.github.lijiahua1024.rotcennoc.testmods.animal.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.animal.AnimalProbeState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.animal.Animal;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Animal.class)
abstract class AnimalProbeMixin {
    @ModifyVariable(method = "spawnChildFromBreeding", at = @At("STORE"))
    public AgeableMob artynis$probeBabySpawn(@Nullable AgeableMob child, ServerLevel serverLevel, Animal partner) {
        if (!AnimalProbeState.interrupt) {
            return child;
        }
        Animal self = (Animal) (Object) this;
        self.setAge(6000);
        partner.setAge(6000);
        self.resetLove();
        partner.resetLove();
        return null;
    }
}
