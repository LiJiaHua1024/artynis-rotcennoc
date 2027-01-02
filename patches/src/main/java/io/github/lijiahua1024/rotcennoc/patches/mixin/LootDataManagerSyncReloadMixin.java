package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.level.storage.loot.LootDataManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Unlisted Fabric API conflict ({@code fabric-resource-conditions-api-v1 :: LootManagerMixin}):
 * {@code DataPackContentsMixin#hookReload} sets {@code ResourceConditionsImpl.CURRENT_REGISTRIES}
 * on the calling thread, and {@code LootManagerMixin#load} reads it once per {@code LootDataType}
 * before {@code CompletableFuture.runAsync}. When a caller passes a synchronous {@link Executor}
 * such as {@code Runnable::run}, {@code LootManagerMixin#runAsyncEnd} removes the calling thread's
 * {@code CURRENT_REGISTRIES} during the first {@code LootDataType}, causing subsequent types to
 * fail with {@link NullPointerException}. Preserving and restoring {@code CURRENT_REGISTRIES}
 * around each inline parse task keeps both synchronous reloads and Fabric resource conditions working.
 */
@Mixin(value = LootDataManager.class, priority = 1500)
public abstract class LootDataManagerSyncReloadMixin {
    @WrapOperation(
            method = "scheduleElementParse(Lnet/minecraft/world/level/storage/loot/LootDataType;Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/concurrent/Executor;Ljava/util/Map;)Ljava/util/concurrent/CompletableFuture;",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
                    remap = false
            )
    )
    private static CompletableFuture<Void> artynis$preserveFabricConditionRegistriesOnSyncExecutor(
            Runnable task, Executor executor, Operation<CompletableFuture<Void>> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(task, executor);
        }
        return original.call(ForgeRuntimeBridge.wrapLootParsePreservingFabricRegistries(task), executor);
    }
}
