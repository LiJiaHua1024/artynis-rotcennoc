package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Q0460: {@code net/minecraft/gametest/framework/GameTestRegistry#m_177513_} (useTestGeneratorMethod).
 *
 * <p>Covers {@code patches/net/minecraft/gametest/framework/GameTestRegistry.java.patch#2.1}:
 * skipping {@code newInstance()} when the generator method is {@code static}.
 */
public final class Q0460Scenario implements QuestionScenario {
    private static final String PREFIX = "q0460_";

    @Override
    public String questionId() {
        return "Q0460";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        cleanup();
        try {
            // Case 1: static @GameTestGenerator on class without accessible constructor.
            // Forge skips newInstance(); reverted vanilla fails with RuntimeException.
            GameTestRegistry.register(StaticGeneratorHolder.class);
            // Case 2: instance @GameTestGenerator covers the !Modifier.isStatic branch.
            GameTestRegistry.register(InstanceGeneratorHolder.class);

            List<String> registered = new ArrayList<>();
            for (TestFunction fn : GameTestRegistry.getAllTestFunctions()) {
                if (fn.getTestName().startsWith(PREFIX)) {
                    registered.add(fn.getTestName());
                }
            }
            Collections.sort(registered);
            JsonObject out = new JsonObject();
            JsonArray arr = new JsonArray();
            for (String name : registered) {
                arr.add(name);
            }
            out.add("registeredTests", arr);
            ctx.recordReturn("GameTestRegistry.useTestGeneratorMethod", out);
        } finally {
            cleanup();
        }
    }

    private static void cleanup() {
        GameTestRegistry.getAllTestFunctions().removeIf(fn -> fn.getTestName().startsWith(PREFIX));
        GameTestRegistry.getAllTestClassNames().remove(StaticGeneratorHolder.class.getSimpleName());
        GameTestRegistry.getAllTestClassNames().remove(InstanceGeneratorHolder.class.getSimpleName());
    }

    public static final class StaticGeneratorHolder {
        private StaticGeneratorHolder() {
        }

        @GameTestGenerator
        public static Collection<TestFunction> genStatic() {
            return List.of(new TestFunction(
                    "q0460", PREFIX + "static", "q0460:static", Rotation.NONE, 100, 0L, false, 1, 1, helper -> {}));
        }
    }

    public static final class InstanceGeneratorHolder {
        public InstanceGeneratorHolder() {
        }

        @GameTestGenerator
        public Collection<TestFunction> genInstance() {
            return List.of(new TestFunction(
                    "q0460", PREFIX + "instance", "q0460:instance", Rotation.NONE, 100, 0L, false, 1, 1, helper -> {}));
        }
    }
}
