package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;

/** Recipe#getRemainingItems (m_7457_) over random container stacks with / without crafting remainders. */
final class RecipeRemainderCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    RecipeRemainderCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonArray slots = c.getAsJsonArray("slots");
        SimpleContainer inv = new SimpleContainer(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            JsonElement element = slots.get(i);
            if (element.isJsonNull()) {
                continue;
            }
            JsonObject s = element.getAsJsonObject();
            ItemStack stack = new ItemStack(CaseRecorder.item(s.get("item")), s.get("count").getAsInt());
            if (s.has("remTag")) {
                stack.getOrCreateTag().putString("rem_tag", s.get("remTag").getAsString());
            }
            inv.setItem(i, stack);
        }
        Recipe<SimpleContainer> recipe = new Recipe<>() {
            @Override
            public boolean matches(SimpleContainer container, Level level) {
                return false;
            }

            @Override
            public ItemStack assemble(SimpleContainer container, RegistryAccess registryAccess) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean canCraftInDimensions(int width, int height) {
                return true;
            }

            @Override
            public ItemStack getResultItem(RegistryAccess registryAccess) {
                return ItemStack.EMPTY;
            }

            @Override
            public ResourceLocation getId() {
                return new ResourceLocation(TestMod.MOD_ID, "judge_dummy_recipe");
            }

            @Override
            public RecipeSerializer<?> getSerializer() {
                return RecipeSerializer.SHAPELESS_RECIPE;
            }

            @Override
            public RecipeType<?> getType() {
                return RecipeType.CRAFTING;
            }
        };
        JsonObject out = new JsonObject();
        NonNullList<ItemStack>[] remaining = new NonNullList[1];
        out.addProperty("outcome", CaseRecorder.outcome(() -> remaining[0] = recipe.getRemainingItems(inv)));
        if (remaining[0] != null) {
            JsonArray arr = new JsonArray();
            for (ItemStack stack : remaining[0]) {
                arr.add(NbtJson.itemStack(stack));
            }
            out.add("remaining", arr);
        }
        rec.result("Recipe.getRemainingItems", out);
    }
}
