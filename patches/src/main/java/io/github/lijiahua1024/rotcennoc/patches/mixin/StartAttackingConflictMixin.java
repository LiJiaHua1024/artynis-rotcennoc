package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ChangeTargetBridge;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.behavior.declarative.MemoryAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Task 23 startattack group (StartAttacking#m_257271_ / lambda$create$1) conflict patch:
 * keeps the vanilla lambda bytecode and MemoryAccessor.set INVOKE so puzzles-lib's
 * @ModifyVariable (LOAD ordinal=1) and @Inject at set still apply, while firing Forge's
 * LivingChangeTargetEvent (BEHAVIOR_TARGET) before the set and honoring cancel / new target.
 */
@Mixin(value = StartAttacking.class, priority = 1500)
public abstract class StartAttackingConflictMixin {
    @Inject(
            method = {"method_47123(Ljava/util/function/Predicate;Ljava/util/function/Function;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Mob;J)Z", "lambda$create$1(Ljava/util/function/Predicate;Ljava/util/function/Function;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Mob;J)Z", "lambda$create$2(Ljava/util/function/Predicate;Ljava/util/function/Function;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Mob;J)Z"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/behavior/declarative/MemoryAccessor;set(Ljava/lang/Object;)V", shift = At.Shift.BEFORE),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private static void artynis$forgeChangeTarget(Predicate canAttack, Function targetFinder,
                                                   MemoryAccessor memoryAccessor, MemoryAccessor memoryAccessor2,
                                                   ServerLevel level, Mob mob, long time,
                                                   CallbackInfoReturnable<Boolean> cir,
                                                   Optional optional, LivingEntity livingentity) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ChangeTargetBridge.Result result = ChangeTargetBridge.onLivingChangeTarget(mob, livingentity, true);
        if (result.canceled()) {
            cir.setReturnValue(false);
            cir.cancel();
            return;
        }
        if (result.newTarget() != livingentity) {
            memoryAccessor.set(result.newTarget());
            memoryAccessor2.erase();
            cir.setReturnValue(true);
            cir.cancel();
        }
    }
}
