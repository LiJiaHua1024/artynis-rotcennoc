package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Map;
import java.util.function.BiConsumer;

/**
 * D32: Forge replaces {@code LootDataManager#method_51189}'s inner lambda with a 5-arg lambda that
 * bypasses vanilla {@code method_51195}, where Fabric API's {@code fabric-resource-conditions-api-v1}
 * {@code LootManagerMixin#applyResourceConditions} evaluates {@code "fabric:load_conditions"}.
 * Redirecting {@code Map#forEach} inside {@code method_51189} routes each loot entry back through
 * {@code method_51195} (so Fabric's {@code runAsync}/{@code applyResourceConditions}/{@code runAsyncEnd}
 * all execute normally) while binding the real {@link ResourceManager} for {@link LootDataTypeMixin}
 * to forward to Forge's 3-arg {@code LootDataType#deserialize(ResourceLocation, JsonElement, ResourceManager)}.
 */
@Mixin(LootDataManager.class)
public abstract class D32LootDataManagerMixin {
    @Shadow(remap = false)
    private static <T> void method_51195(
            LootDataType<T> type,
            Map<ResourceLocation, T> map,
            ResourceLocation id,
            JsonElement json
    ) {
        throw new AssertionError();
    }

    @Redirect(
            method = "method_51189",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V"
            ),
            remap = false
    )
    private static <T> void artynis$routeLootEntriesThroughVanillaLambda(
            Map<ResourceLocation, JsonElement> map1,
            BiConsumer<ResourceLocation, JsonElement> originalConsumer,
            ResourceManager resourceManager,
            LootDataType<T> type,
            Map<ResourceLocation, T> map
    ) {
        if (!KernelConfig.isEnabled()) {
            map1.forEach(originalConsumer);
            return;
        }
        ArtynisForgeBootstrap.runWithLootResourceManager(resourceManager, () ->
                map1.forEach((id, json) -> method_51195(type, map, id, json))
        );
    }
}
