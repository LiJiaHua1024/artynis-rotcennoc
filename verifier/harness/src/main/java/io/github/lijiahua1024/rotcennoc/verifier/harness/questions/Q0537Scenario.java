package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraftforge.common.crafting.conditions.ICondition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q0537: {@code net/minecraft/server/ServerAdvancementManager#m_5787_} (apply).
 *
 * <p>Covers {@code patches/net/minecraft/server/ServerAdvancementManager.java.patch#2.1}:
 * deserializing advancements with {@code this.context} and skipping entries whose Forge
 * conditions evaluate to {@code false} (returning {@code null} from {@code Advancement.Builder.fromJson}).
 */
public final class Q0537Scenario implements QuestionScenario {
    private static final ResourceLocation TAG_ID = new ResourceLocation(TestMod.MOD_ID, "q0537_present_tag");
    private static final ResourceLocation ADV_PLAIN = new ResourceLocation(TestMod.MOD_ID, "q0537_plain");
    private static final ResourceLocation ADV_FALSE = new ResourceLocation(TestMod.MOD_ID, "q0537_cond_false");
    private static final ResourceLocation ADV_TRUE = new ResourceLocation(TestMod.MOD_ID, "q0537_cond_true");
    private static final ResourceLocation ADV_TAG = new ResourceLocation(TestMod.MOD_ID, "q0537_cond_context_tag");

    private static final String JSON_PLAIN =
            "{\"criteria\":{\"step\":{\"trigger\":\"minecraft:impossible\"}}}";
    private static final String JSON_FALSE =
            "{\"conditions\":[{\"type\":\"forge:false\"}],\"criteria\":{\"step\":{\"trigger\":\"minecraft:impossible\"}}}";
    private static final String JSON_TRUE =
            "{\"conditions\":[{\"type\":\"forge:true\"}],\"criteria\":{\"step\":{\"trigger\":\"minecraft:impossible\"}}}";
    private static final String JSON_TAG =
            "{\"conditions\":[{\"type\":\"forge:not\",\"value\":{\"type\":\"forge:tag_empty\",\"tag\":\""
                    + TestMod.MOD_ID + ":q0537_present_tag\"}}],"
                    + "\"criteria\":{\"step\":{\"trigger\":\"minecraft:impossible\"}}}";

    private static final class ExposedAdvancementManager extends ServerAdvancementManager {
        ExposedAdvancementManager(LootDataManager lootData, ICondition.IContext context) {
            super(lootData, context);
        }

        void runApply(Map<ResourceLocation, JsonElement> objects, ResourceManager resourceManager, ProfilerFiller profiler) {
            super.apply(objects, resourceManager, profiler);
        }
    }

    @Override
    public String questionId() {
        return "Q0537";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ICondition.IContext customContext = new ICondition.IContext() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> Map<ResourceLocation, Collection<Holder<T>>> getAllTags(ResourceKey<? extends Registry<T>> registry) {
                if (Registries.ITEM.equals(registry)) {
                    Holder<T> holder = (Holder<T>) BuiltInRegistries.ITEM.wrapAsHolder(Items.APPLE);
                    return Map.of(TAG_ID, List.of(holder));
                }
                return Map.of();
            }
        };

        // Case 1: Plain advancement (builder != null branch).
        runApplyCase(server, ctx, customContext, "plain_advancement", Map.of(ADV_PLAIN, JsonParser.parseString(JSON_PLAIN)));

        // Case 2: Condition false -> builder == null branch skips entry cleanly on Forge; NPE on revert.
        runApplyCase(server, ctx, customContext, "condition_false_skipped", Map.of(ADV_FALSE, JsonParser.parseString(JSON_FALSE)));

        // Case 3: Mixed map with true and false conditions -> only true loaded.
        Map<ResourceLocation, JsonElement> mixed = new LinkedHashMap<>();
        mixed.put(ADV_TRUE, JsonParser.parseString(JSON_TRUE));
        mixed.put(ADV_FALSE, JsonParser.parseString(JSON_FALSE));
        runApplyCase(server, ctx, customContext, "mixed_true_and_false", mixed);

        // Case 4: Context-dependent tag condition -> loaded with customContext, skipped/NPE with IContext.EMPTY on revert.
        runApplyCase(server, ctx, customContext, "context_tag_not_empty", Map.of(ADV_TAG, JsonParser.parseString(JSON_TAG)));
    }

    private static void runApplyCase(MinecraftServer server, ScenarioContext ctx, ICondition.IContext context,
                                     String caseName, Map<ResourceLocation, JsonElement> inputs) {
        ExposedAdvancementManager manager = new ExposedAdvancementManager(server.getLootData(), context);
        String outcome = "ok";
        try {
            manager.runApply(inputs, server.getResourceManager(), InactiveProfiler.INSTANCE);
        } catch (Exception e) {
            outcome = "exception:" + e.getClass().getSimpleName();
        }
        List<String> loadedIds = new ArrayList<>();
        for (Advancement adv : manager.getAllAdvancements()) {
            loadedIds.add(adv.getId().toString());
        }
        Collections.sort(loadedIds);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("outcome", outcome);
        out.addProperty("loadedCount", loadedIds.size());
        JsonArray arr = new JsonArray();
        for (String id : loadedIds) {
            arr.add(id);
        }
        out.add("loadedIds", arr);
        ctx.recordReturn("ServerAdvancementManager.apply", out);
    }
}
