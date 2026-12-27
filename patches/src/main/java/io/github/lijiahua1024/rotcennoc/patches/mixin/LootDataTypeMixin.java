package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;

/**
 * Restores vanilla 2-arg LootDataType#deserialize(ResourceLocation, JsonElement) (Intermediary method_51204)
 * after PatchEngine removes the superseded vanilla body whose field descriptor changed from BiFunction to TriFunction.
 * Allows Fabric API's fabric-resource-conditions-api-v1 LootManagerMixin (targeting LootDataManager#method_51195)
 * and any Fabric caller of LootDataType#deserialize(id, json) to link and delegate to Forge's 3-arg deserialize.
 */
@Mixin(LootDataType.class)
public abstract class LootDataTypeMixin<T> {
    @SuppressWarnings("unchecked")
    public Optional<T> method_51204(ResourceLocation id, JsonElement json) {
        return (Optional<T>) ArtynisForgeBootstrap.deserializeLootDataType((LootDataType<?>) (Object) this, id, json);
    }
}
