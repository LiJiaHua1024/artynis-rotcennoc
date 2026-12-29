package io.github.lijiahua1024.rotcennoc.testmods.item0.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.item0.Item0ReproState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.IntConsumer;

@Mixin(LivingEntity.class)
public abstract class Item0LivingHealLambdaMixin {
    @Shadow
    public abstract float getHealth();

    @Unique
    private int artynisItem0$lambdaBonus = 0;

    @Inject(method = "heal(F)V", at = @At(value = "RETURN", ordinal = 0))
    private void artynisItem0$onHealReturn(float amount, CallbackInfo ci) {
        IntConsumer consumer = v -> {
            this.artynisItem0$lambdaBonus = (v > 0 && this.getHealth() >= 0.0F) ? (v + 3) : 1;
        };
        consumer.accept(Math.round(amount));
        if (Item0ReproState.ACTIVE.get()) {
            Item0ReproState.HITS.incrementAndGet();
            Item0ReproState.LAST_BONUS.set(this.artynisItem0$lambdaBonus);
        }
    }
}
