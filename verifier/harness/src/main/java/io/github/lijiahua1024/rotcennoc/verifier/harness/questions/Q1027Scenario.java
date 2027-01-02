package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q1027: {@code net/minecraft/world/item/CreativeModeTab#m_269498_} (buildContents).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/CreativeModeTab.java.patch#3.1}:
 * delegating to {@code ForgeHooks.onCreativeModeTabBuildContents(...)}, which deduplicates and
 * merges duplicate stack visibilities into {@code PARENT_AND_SEARCH_TABS} instead of throwing
 * {@code IllegalStateException}.
 */
public final class Q1027Scenario implements QuestionScenario {
    private static final ResourceLocation TAB_ID = new ResourceLocation(TestMod.MOD_ID, "q1027_dedup_tab");

    @Override
    public String questionId() {
        return "Q1027";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CreativeModeTab tab = getOrRegisterTab();
        CreativeModeTab.ItemDisplayParameters params =
                new CreativeModeTab.ItemDisplayParameters(FeatureFlags.DEFAULT_FLAGS, false, level.registryAccess());
        String outcome = "ok";
        int displaySize = -1;
        int searchSize = -1;
        try {
            tab.buildContents(params);
            displaySize = tab.getDisplayItems().size();
            searchSize = tab.getSearchTabDisplayItems().size();
        } catch (IllegalStateException e) {
            outcome = "exception:" + e.getClass().getSimpleName();
        }
        JsonObject out = new JsonObject();
        out.addProperty("outcome", outcome);
        out.addProperty("displaySize", displaySize);
        out.addProperty("searchSize", searchSize);
        ctx.recordReturn("CreativeModeTab.buildContents", out);
    }

    @SuppressWarnings("unchecked")
    private static CreativeModeTab getOrRegisterTab() {
        CreativeModeTab existing = BuiltInRegistries.CREATIVE_MODE_TAB.get(TAB_ID);
        if (existing != null) {
            return existing;
        }
        MappedRegistry<CreativeModeTab> reg =
                (MappedRegistry<CreativeModeTab>) (Object) BuiltInRegistries.CREATIVE_MODE_TAB;
        reg.unfreeze();
        try {
            CreativeModeTab tab = CreativeModeTab.builder()
                    .title(Component.literal("Q1027"))
                    .icon(() -> new ItemStack(Items.APPLE))
                    .displayItems((params, output) -> {
                        output.accept(new ItemStack(Items.APPLE), CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
                        output.accept(new ItemStack(Items.APPLE), CreativeModeTab.TabVisibility.PARENT_TAB_ONLY);
                    })
                    .build();
            return Registry.register(reg, TAB_ID, tab);
        } finally {
            reg.freeze();
        }
    }
}
