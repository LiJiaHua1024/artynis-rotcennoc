package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.world.item.crafting.Ingredient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * D32: In {@link Ingredient#fromJson(JsonElement, boolean)}, bypasses Forge's
 * {@code CraftingHelper.getIngredient} when parsing a Fabric mod recipe or a JSON object carrying
 * Fabric API's {@code "fabric:type"} discriminator, allowing Fabric API's {@code IngredientMixin}
 * (which injects right before {@code Ingredient.valueFromJson}) to deserialize Fabric custom
 * ingredients without throwing {@code Custom ingredient cannot be used inside an array ingredient}.
 */
@Mixin(Ingredient.class)
public abstract class D32IngredientMixin {
    @Redirect(
            method = "fromJson(Lcom/google/gson/JsonElement;Z)Lnet/minecraft/world/item/crafting/Ingredient;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/common/crafting/CraftingHelper;getIngredient(Lcom/google/gson/JsonElement;Z)Lnet/minecraft/class_1856;",
                    remap = false
            )
    )
    private static Ingredient artynis$bypassForgeCraftingHelperForFabricIngredients(
            JsonElement json, boolean allowEmpty
    ) {
        if (ArtynisD32Bridge.shouldUseVanillaIngredientParsing(json)) {
            return null;
        }
        return ArtynisD32Bridge.invokeForgeCraftingHelperGetIngredient(json, allowEmpty);
    }
}
