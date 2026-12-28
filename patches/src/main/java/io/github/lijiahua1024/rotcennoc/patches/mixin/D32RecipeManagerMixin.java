package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * D32: Parses Fabric mod recipes using pure vanilla/Fabric semantics (skipping Forge's
 * {@code "conditions"} evaluation and Forge's {@code CraftingHelper} ingredient/result extensions),
 * while vanilla, world datapacks, and Forge mods continue through Forge's full recipe pipeline.
 */
@Mixin(RecipeManager.class)
public abstract class D32RecipeManagerMixin {
    @Shadow
    @Final
    private static Logger LOGGER;

    @Shadow
    private Map<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> recipes;

    @Shadow
    private Map<ResourceLocation, Recipe<?>> byName;

    @Unique
    private Map<ResourceLocation, JsonElement> artynis$fabricRecipes;

    @Inject(
            method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD")
    )
    private void artynis$extractFabricModRecipes(
            Map<ResourceLocation, JsonElement> object,
            ResourceManager resourceManager,
            ProfilerFiller profiler,
            CallbackInfo ci
    ) {
        this.artynis$fabricRecipes = null;
        if (!KernelConfig.isEnabled() || object == null || object.isEmpty() || resourceManager == null) {
            return;
        }
        Map<ResourceLocation, JsonElement> extracted = new LinkedHashMap<>();
        Iterator<Map.Entry<ResourceLocation, JsonElement>> it = object.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ResourceLocation, JsonElement> entry = it.next();
            ResourceLocation id = entry.getKey();
            ResourceLocation fileLoc = new ResourceLocation(id.getNamespace(), "recipes/" + id.getPath() + ".json");
            Optional<Resource> res = resourceManager.getResource(fileLoc);
            if (res.isPresent() && ArtynisD32Bridge.isFabricModResource(res.get(), PackType.SERVER_DATA, fileLoc)) {
                extracted.put(id, entry.getValue());
                it.remove();
            }
        }
        if (!extracted.isEmpty()) {
            this.artynis$fabricRecipes = extracted;
        }
    }

    @Inject(
            method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/world/item/crafting/RecipeManager;byName:Ljava/util/Map;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$parseAndMergeFabricModRecipes(
            Map<ResourceLocation, JsonElement> object,
            ResourceManager resourceManager,
            ProfilerFiller profiler,
            CallbackInfo ci
    ) {
        Map<ResourceLocation, JsonElement> extracted = this.artynis$fabricRecipes;
        this.artynis$fabricRecipes = null;
        if (extracted == null || extracted.isEmpty()) {
            return;
        }

        Map<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> byType = new LinkedHashMap<>();
        for (Map.Entry<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> e : this.recipes.entrySet()) {
            byType.put(e.getKey(), new LinkedHashMap<>(e.getValue()));
        }
        Map<ResourceLocation, Recipe<?>> allByName = new LinkedHashMap<>(this.byName);

        ArtynisD32Bridge.enterFabricDataScope();
        try {
            for (Map.Entry<ResourceLocation, JsonElement> entry : extracted.entrySet()) {
                ResourceLocation id = entry.getKey();
                JsonElement elem = entry.getValue();
                object.put(id, elem);
                try {
                    JsonObject jsonObj = GsonHelper.convertToJsonObject(elem, "top element");
                    String typeStr = GsonHelper.getAsString(jsonObj, "type");
                    RecipeSerializer<?> serializer = BuiltInRegistries.RECIPE_SERIALIZER
                            .getOptional(new ResourceLocation(typeStr))
                            .orElseThrow(() -> new JsonSyntaxException("Invalid or unsupported recipe type '" + typeStr + "'"));
                    Recipe<?> recipe = serializer.fromJson(id, jsonObj);
                    if (recipe != null) {
                        byType.computeIfAbsent(recipe.getType(), k -> new LinkedHashMap<>()).put(id, recipe);
                        allByName.put(id, recipe);
                    }
                } catch (IllegalArgumentException | JsonParseException ex) {
                    LOGGER.error("Parsing error loading recipe {}", id, ex);
                }
            }
        } finally {
            ArtynisD32Bridge.exitFabricDataScope();
        }

        ImmutableMap.Builder<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> recipesBuilder = ImmutableMap.builder();
        for (Map.Entry<RecipeType<?>, Map<ResourceLocation, Recipe<?>>> e : byType.entrySet()) {
            recipesBuilder.put(e.getKey(), ImmutableMap.copyOf(e.getValue()));
        }
        this.recipes = recipesBuilder.build();
        this.byName = ImmutableMap.copyOf(allByName);
    }
}
