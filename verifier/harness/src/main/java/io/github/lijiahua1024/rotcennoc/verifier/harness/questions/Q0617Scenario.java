package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackResources;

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
        PackResources vanillaPack = server.getResourceManager().listPacks()
                .filter(p -> p instanceof AbstractPackResources && "vanilla".equals(p.packId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Expected vanilla AbstractPackResources"));

        String text = vanillaPack.toString();
        String expectedSuffix = ": " + vanillaPack.packId();
        boolean matchesFormat = text.endsWith(expectedSuffix) && !text.contains("@");

        JsonObject out = new JsonObject();
        out.addProperty("packId", vanillaPack.packId());
        out.addProperty("endsWithPackIdFormat", matchesFormat);
        ctx.recordReturn("AbstractPackResources.toString", out);
    }
}
