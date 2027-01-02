package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackResources;

import java.util.List;

/**
 * Q0617: {@code net/minecraft/server/packs/AbstractPackResources#toString}.
 *
 * <p>Covers {@code patches/net/minecraft/server/packs/AbstractPackResources.java.patch#1.1}:
 * formats {@code toString()} as {@code "<class>: <packId>"} instead of {@code Object#toString()}.
 */
public final class Q0617Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0617";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        List<PackResources> packs = server.getResourceManager().listPacks()
                .filter(p -> p instanceof AbstractPackResources)
                .toList();
        if (packs.isEmpty()) {
            throw new IllegalStateException("Expected at least one AbstractPackResources");
        }
        boolean allMatchFormat = true;
        for (PackResources pack : packs) {
            String text = pack.toString();
            String expectedSuffix = ": " + pack.packId();
            if (!text.endsWith(expectedSuffix) || text.contains("@")) {
                allMatchFormat = false;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("foundAny", true);
        out.addProperty("allMatchPackIdFormat", allMatchFormat);
        ctx.recordReturn("AbstractPackResources.toString", out);
    }
}
