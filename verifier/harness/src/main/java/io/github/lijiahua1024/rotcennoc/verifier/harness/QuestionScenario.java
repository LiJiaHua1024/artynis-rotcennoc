package io.github.lijiahua1024.rotcennoc.verifier.harness;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * Contract for per-question Stage 3 verifier scenarios (D35).
 *
 * <p>Each question lives in its own file under
 * {@code verifier/harness/src/main/java/io/github/lijiahua1024/rotcennoc/verifier/harness/questions/QxxxxScenario.java}
 * with a public no-arg constructor and is discovered automatically at build time without editing
 * any shared registry file.
 */
public interface QuestionScenario {
    /** Question ID from {@code verifier/split/questions.json}, e.g. {@code "Q0590"}. */
    String questionId();

    /**
     * World positions whose chunks must be force-loaded and promoted to {@code ENTITY_TICKING}
     * before {@link #run} executes.
     */
    default List<BlockPos> arenaPositions() {
        return List.of(QuestionArena.ORIGIN);
    }

    /** Executes deterministic scenario actions and records observations into {@code ctx}. */
    void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) throws Exception;

    /** Optional scenario-specific cleanup invoked in a {@code finally} block after {@link #run}. */
    default void cleanup(MinecraftServer server, ServerLevel level) {
    }
}
