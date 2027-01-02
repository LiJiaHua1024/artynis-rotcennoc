package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.FireworkStarItem;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1036: {@code net/minecraft/world/item/FireworkStarItem#m_41256_} (appendHoverText).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/FireworkStarItem.java.patch#1.1}:
 * {@code FireworkRocketItem.Shape.getShape(tag)} instead of {@code byId(tag.getByte("Type"))}.
 */
public final class Q1036Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1036";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag forgeOverride = new CompoundTag();
        forgeOverride.putByte("Type", (byte) 0);
        forgeOverride.putString("forge:shape_type", "STAR");

        CompoundTag vanillaOnly = new CompoundTag();
        vanillaOnly.putByte("Type", (byte) 1);

        CompoundTag unknownForgeShape = new CompoundTag();
        unknownForgeShape.putByte("Type", (byte) 1);
        unknownForgeShape.putString("forge:shape_type", "NONEXISTENT_Q1036");

        recordCase(ctx, "forge_shape_override", forgeOverride);
        recordCase(ctx, "vanilla_type_only", vanillaOnly);
        recordCase(ctx, "unknown_forge_shape", unknownForgeShape);
    }

    private static void recordCase(ScenarioContext ctx, String caseName, CompoundTag tag) {
        List<Component> tooltip = new ArrayList<>();
        FireworkStarItem.appendHoverText(tag, tooltip);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        JsonArray lines = new JsonArray();
        for (Component line : tooltip) {
            lines.add(line.getString());
        }
        out.add("tooltip", lines);
        ctx.recordReturn("FireworkStarItem.appendHoverText", out);
    }
}
