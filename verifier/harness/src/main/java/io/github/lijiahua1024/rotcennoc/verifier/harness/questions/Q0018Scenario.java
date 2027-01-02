package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.datafixers.types.Type;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.fixes.References;

/**
 * Q0018: {@code net/minecraft/Util#m_137551_} (doFetchChoiceType).
 *
 * <p>Covers {@code patches/net/minecraft/Util.java.patch#2.1}:
 * downgrading {@code LOGGER.error("No data fixer registered for {}", name)} to {@code LOGGER.debug}.
 * When reverted, {@code TraceLogAppender} captures the emitted {@code ERROR} log in the trace.
 */
public final class Q0018Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0018";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        boolean prevCheck = SharedConstants.CHECK_DATA_FIXER_SCHEMA;
        SharedConstants.CHECK_DATA_FIXER_SCHEMA = true;
        try {
            Type<?> chestType = Util.fetchChoiceType(References.BLOCK_ENTITY, "minecraft:chest");
            JsonObject validOut = new JsonObject();
            validOut.addProperty("case", "valid_choice_type");
            validOut.addProperty("found", chestType != null);
            ctx.recordReturn("Util.doFetchChoiceType", validOut);

            Type<?> missingType = Util.fetchChoiceType(References.BLOCK_ENTITY, "rotcennoc_testmod:q0018_missing_be");
            JsonObject missingOut = new JsonObject();
            missingOut.addProperty("case", "missing_choice_type");
            missingOut.addProperty("found", missingType != null);
            ctx.recordReturn("Util.doFetchChoiceType", missingOut);
        } finally {
            SharedConstants.CHECK_DATA_FIXER_SCHEMA = prevCheck;
        }
    }
}
