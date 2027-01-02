package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BannerItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BannerPattern;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1011: {@code net/minecraft/world/item/BannerItem#m_40542_} (appendHoverTextFromBannerBlockEntityTag).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BannerItem.java.patch#1.1}:
 * uses the banner pattern's namespace instead of hardcoding {@code minecraft} in the translation key.
 */
public final class Q1011Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_PATTERN_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1011_pattern");
    private static final String CUSTOM_HASH_NAME = "q1011_pat";

    @Override
    public String questionId() {
        return "Q1011";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ensurePatternRegistered();
        record(ctx, "custom_namespace_pattern", CUSTOM_HASH_NAME, DyeColor.RED);
        record(ctx, "vanilla_pattern", "bs", DyeColor.BLUE);
    }

    private static void record(ScenarioContext ctx, String caseName, String hashName, DyeColor color) {
        ItemStack banner = new ItemStack(Items.WHITE_BANNER);
        CompoundTag bet = new CompoundTag();
        ListTag patterns = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("Pattern", hashName);
        entry.putInt("Color", color.getId());
        patterns.add(entry);
        bet.put("Patterns", patterns);
        banner.addTagElement("BlockEntityTag", bet);

        List<Component> tooltip = new ArrayList<>();
        BannerItem.appendHoverTextFromBannerBlockEntityTag(banner, tooltip);

        JsonArray keys = new JsonArray();
        for (Component c : tooltip) {
            if (c.getContents() instanceof TranslatableContents tc) {
                keys.add(tc.getKey());
            } else {
                keys.add(c.getString());
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("translationKeys", keys);
        ctx.recordReturn("BannerItem.appendHoverTextFromBannerBlockEntityTag", out);
    }

    @SuppressWarnings("unchecked")
    private static void ensurePatternRegistered() {
        if (BuiltInRegistries.BANNER_PATTERN.containsKey(CUSTOM_PATTERN_ID)) {
            return;
        }
        MappedRegistry<BannerPattern> reg = (MappedRegistry<BannerPattern>) BuiltInRegistries.BANNER_PATTERN;
        reg.unfreeze();
        try {
            Registry.register(BuiltInRegistries.BANNER_PATTERN, CUSTOM_PATTERN_ID, new BannerPattern(CUSTOM_HASH_NAME));
        } finally {
            reg.freeze();
        }
    }
}
