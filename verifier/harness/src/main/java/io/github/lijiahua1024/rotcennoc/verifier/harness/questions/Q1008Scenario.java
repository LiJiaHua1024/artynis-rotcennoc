package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;

/**
 * Q1008: {@code net/minecraft/world/inventory/Slot#m_7543_} (getNoItemIcon).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/Slot.java.patch#1.1}:
 * returning {@code backgroundPair} set via {@code setBackground(atlas, sprite)} instead of {@code null}.
 */
public final class Q1008Scenario implements QuestionScenario {
    private static final ResourceLocation ATLAS = new ResourceLocation("minecraft", "textures/atlas/blocks.png");
    private static final ResourceLocation SPRITE = new ResourceLocation("minecraft", "item/empty_armor_slot_helmet");

    @Override
    public String questionId() {
        return "Q1008";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Slot slot = new Slot(new SimpleContainer(1), 0, 0, 0);
        record(ctx, "unset", slot.getNoItemIcon());
        slot.setBackground(ATLAS, SPRITE);
        record(ctx, "set_background", slot.getNoItemIcon());
    }

    private static void record(ScenarioContext ctx, String caseName, Pair<ResourceLocation, ResourceLocation> pair) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", pair == null);
        out.addProperty("atlas", pair == null ? "null" : pair.getFirst().toString());
        out.addProperty("sprite", pair == null ? "null" : pair.getSecond().toString());
        ctx.recordReturn("Slot.getNoItemIcon", out);
    }
}
