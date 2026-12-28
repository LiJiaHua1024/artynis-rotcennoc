package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * D32: Runs at priority 1500 (strictly after Fabric API's {@code fabric-resource-conditions-api-v1}
 * {@code LootManagerMixin#load} at priority 1000) to execute vanilla
 * {@code LootDataManager#method_51189} (which evaluates {@code "fabric:load_conditions"} in
 * {@code method_51195} and cleans up Fabric's {@code dynamicRegistryManagerMap}) while binding the
 * real {@link ResourceManager} for {@link LootDataTypeMixin} -> Forge's 3-arg
 * {@code LootDataType#deserialize(ResourceLocation, JsonElement, ResourceManager)}.
 */
@Mixin(value = LootDataManager.class, priority = 1500)
public abstract class D32LootDataManagerMixin {
    @Inject(
            method = "scheduleElementParse",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"
            ),
            locals = LocalCapture.CAPTURE_FAILHARD,
            cancellable = true
    )
    private static <T> void artynis$runVanillaLootParseWithFabricConditions(
            LootDataType<T> type,
            ResourceManager resourceManager,
            Executor executor,
            Map<LootDataType<?>, Map<ResourceLocation, ?>> elements,
            CallbackInfoReturnable<CompletableFuture<?>> cir,
            Map<ResourceLocation, T> map
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        cir.setReturnValue(CompletableFuture.runAsync(
                () -> ArtynisForgeBootstrap.runWithLootResourceManager(
                        resourceManager,
                        () -> ArtynisForgeBootstrap.invokeLootDataManagerVanillaBody(resourceManager, type, map)
                ),
                executor
        ));
    }
}
