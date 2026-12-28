package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.DeserializationContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.storage.loot.LootDataManager;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * D32: Parses Fabric mod advancements with pure vanilla/Fabric semantics (ignoring top-level Forge
 * {@code "conditions"} / {@code "advancements"} wrapper keys), while vanilla, world datapacks, and
 * Forge mods continue through Forge's {@code ConditionalAdvancement} pipeline.
 */
@Mixin(ServerAdvancementManager.class)
public abstract class D32ServerAdvancementManagerMixin {
    @Shadow
    @Final
    private static Logger LOGGER;

    @Shadow
    @Final
    private LootDataManager lootData;

    @Unique
    private Map<ResourceLocation, JsonElement> artynis$fabricAdvancements;

    @Unique
    private Map<ResourceLocation, JsonElement> artynis$originalObjectMap;

    @Inject(
            method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD")
    )
    private void artynis$extractFabricModAdvancements(
            Map<ResourceLocation, JsonElement> object,
            ResourceManager resourceManager,
            ProfilerFiller profiler,
            CallbackInfo ci
    ) {
        this.artynis$fabricAdvancements = null;
        this.artynis$originalObjectMap = null;
        if (!KernelConfig.isEnabled() || object == null || object.isEmpty() || resourceManager == null) {
            return;
        }
        Map<ResourceLocation, JsonElement> extracted = new LinkedHashMap<>();
        Iterator<Map.Entry<ResourceLocation, JsonElement>> it = object.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ResourceLocation, JsonElement> entry = it.next();
            ResourceLocation id = entry.getKey();
            ResourceLocation fileLoc = new ResourceLocation(id.getNamespace(), "advancements/" + id.getPath() + ".json");
            Optional<Resource> res = resourceManager.getResource(fileLoc);
            if (res.isPresent() && ArtynisD32Bridge.isFabricModResource(res.get(), PackType.SERVER_DATA, fileLoc)) {
                extracted.put(id, entry.getValue());
                it.remove();
            }
        }
        if (!extracted.isEmpty()) {
            this.artynis$fabricAdvancements = extracted;
            this.artynis$originalObjectMap = object;
        }
    }

    @ModifyArg(
            method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/advancements/AdvancementList;add(Ljava/util/Map;)V"
            ),
            index = 0
    )
    private Map<ResourceLocation, Advancement.Builder> artynis$mergeFabricModAdvancements(
            Map<ResourceLocation, Advancement.Builder> map
    ) {
        Map<ResourceLocation, JsonElement> extracted = this.artynis$fabricAdvancements;
        Map<ResourceLocation, JsonElement> origObject = this.artynis$originalObjectMap;
        this.artynis$fabricAdvancements = null;
        this.artynis$originalObjectMap = null;
        if (extracted == null || extracted.isEmpty()) {
            return map;
        }

        ArtynisD32Bridge.enterFabricDataScope();
        try {
            for (Map.Entry<ResourceLocation, JsonElement> entry : extracted.entrySet()) {
                ResourceLocation id = entry.getKey();
                JsonElement elem = entry.getValue();
                if (origObject != null) {
                    origObject.put(id, elem);
                }
                try {
                    JsonObject raw = GsonHelper.convertToJsonObject(elem, "advancement");
                    JsonObject clean = raw;
                    if (raw.has("conditions") || raw.has("advancements")) {
                        clean = new JsonObject();
                        for (Map.Entry<String, JsonElement> field : raw.entrySet()) {
                            String key = field.getKey();
                            if (!"conditions".equals(key) && !"advancements".equals(key)) {
                                clean.add(key, field.getValue());
                            }
                        }
                    }
                    Advancement.Builder builder = Advancement.Builder.fromJson(
                            clean, new DeserializationContext(id, this.lootData)
                    );
                    if (builder != null) {
                        map.put(id, builder);
                    }
                } catch (Exception ex) {
                    LOGGER.error("Parsing error loading custom advancement {}: {}", id, ex.getMessage());
                }
            }
        } finally {
            ArtynisD32Bridge.exitFabricDataScope();
        }
        return map;
    }
}
