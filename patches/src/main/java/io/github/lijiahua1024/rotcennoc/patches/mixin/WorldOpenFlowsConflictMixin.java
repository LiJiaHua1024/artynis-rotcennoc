package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.level.storage.WorldData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method WorldOpenFlows#doLoadLevel (m_233145_): keeps the vanilla
 * method body and local stores that Collective targets, while adding Forge's additional level save
 * data read, confirmed-warning skip and Forge confirmation screen path.
 */
@Mixin(value = WorldOpenFlows.class, priority = 900)
public abstract class WorldOpenFlowsConflictMixin {
    @Inject(
            method = "doLoadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/worldselection/WorldOpenFlows;loadWorldStem(Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;ZLnet/minecraft/server/packs/repository/PackRepository;)Lnet/minecraft/server/WorldStem;",
                    shift = At.Shift.BEFORE
            )
    )
    private void artynis$readAdditionalSaveData(
            Screen screen, String levelId, boolean safeMode, boolean confirm,
            CallbackInfo ci,
            @Local LevelStorageSource.LevelStorageAccess access) {
        if (KernelConfig.isEnabled()) {
            ClientModConflictBridge.readAdditionalLevelSaveData(access);
        }
    }

    @ModifyVariable(
            method = "doLoadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/serialization/Lifecycle;stable()Lcom/mojang/serialization/Lifecycle;",
                    shift = At.Shift.AFTER
            ),
            argsOnly = true,
            index = 4
    )
    private boolean artynis$skipConfirmedWarning(
            boolean original,
            @Local WorldData worldData) {
        if (KernelConfig.isEnabled() && worldData instanceof PrimaryLevelData
                && ClientModConflictBridge.hasConfirmedExperimentalWarning(worldData)) {
            return false;
        }
        return original;
    }

    @WrapOperation(
            method = "doLoadLevel(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZ)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/worldselection/WorldOpenFlows;askForBackup(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZLjava/lang/Runnable;)V"
            )
    )
    private void artynis$useForgeConfirmation(
            WorldOpenFlows flows, Screen screen, String levelId, boolean legacyWorld,
            Runnable originalCallback, Operation<Void> original,
            @Local(argsOnly = true, index = 3) boolean safeMode) {
        if (KernelConfig.isEnabled() && !legacyWorld) {
            ClientModConflictBridge.createWorldConfirmationScreen(() ->
                    ClientModConflictBridge.invokeDoLoadLevelConfirm(
                            flows, screen, levelId, safeMode, true));
            return;
        }
        original.call(flows, screen, levelId, legacyWorld, originalCallback);
    }
}
