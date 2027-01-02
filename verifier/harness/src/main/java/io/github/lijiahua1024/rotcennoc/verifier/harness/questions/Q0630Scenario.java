package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * Q0630: {@code net/minecraft/server/packs/repository/PackRepository#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/server/packs/repository/PackRepository.java.patch#1.1}:
 * initializes {@code sources} as a mutable {@code LinkedHashSet} instead of {@code ImmutableSet},
 * allowing {@code addPackFinder} to succeed without throwing {@code UnsupportedOperationException}.
 */
public final class Q0630Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0630";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PackRepository repo = new PackRepository();
        final int[] finderCalls = new int[]{0};
        boolean added = false;
        String errorClass = "none";
        try {
            repo.addPackFinder(consumer -> finderCalls[0]++);
            added = true;
        } catch (UnsupportedOperationException e) {
            errorClass = e.getClass().getSimpleName();
        }
        repo.reload();

        JsonObject out = new JsonObject();
        out.addProperty("added", added);
        out.addProperty("errorClass", errorClass);
        out.addProperty("finderCalls", finderCalls[0]);
        ctx.recordReturn("PackRepository.<init>", out);
    }
}
