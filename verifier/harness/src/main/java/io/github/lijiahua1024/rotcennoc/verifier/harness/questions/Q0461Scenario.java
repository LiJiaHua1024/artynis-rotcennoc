package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Q0461: {@code net/minecraft/gametest/framework/GameTestRegistry#m_177515_} (turnMethodIntoTestFunction).
 *
 * <p>Covers {@code patches/net/minecraft/gametest/framework/GameTestRegistry.java.patch#3.1}:
 * respecting {@code @PrefixGameTestTemplate} and {@code templateNamespace}.
 */
public final class Q0461Scenario implements QuestionScenario {
    private static final String PREFIX_KEY = "q0461";

    @Override
    public String questionId() {
        return "Q0461";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        cleanup();
        try {
            GameTestRegistry.register(Q0461TestHolder.class);
            List<TestFunction> found = new ArrayList<>();
            for (TestFunction fn : GameTestRegistry.getAllTestFunctions()) {
                if (fn.getTestName().contains(PREFIX_KEY)) {
                    found.add(fn);
                }
            }
            found.sort(Comparator.comparing(TestFunction::getTestName));

            JsonObject out = new JsonObject();
            JsonArray arr = new JsonArray();
            for (TestFunction fn : found) {
                JsonObject item = new JsonObject();
                item.addProperty("testName", fn.getTestName());
                item.addProperty("structureName", fn.getStructureName());
                arr.add(item);
            }
            out.add("functions", arr);
            ctx.recordReturn("GameTestRegistry.turnMethodIntoTestFunction", out);
        } finally {
            cleanup();
        }
    }

    private static void cleanup() {
        GameTestRegistry.getAllTestFunctions().removeIf(fn -> fn.getTestName().contains(PREFIX_KEY));
        GameTestRegistry.getAllTestClassNames().remove(Q0461TestHolder.class.getSimpleName());
    }

    public static final class Q0461TestHolder {
        public Q0461TestHolder() {
        }

        @PrefixGameTestTemplate(false)
        @GameTest(templateNamespace = "q0461ns", template = "custom_tpl")
        public void q0461UnprefixedCustom(GameTestHelper helper) {
        }

        @PrefixGameTestTemplate(false)
        @GameTest
        public void q0461UnprefixedEmpty(GameTestHelper helper) {
        }

        @GameTest(template = "named_tpl")
        public void q0461PrefixedNamed(GameTestHelper helper) {
        }

        @GameTest
        public void q0461PrefixedEmpty(GameTestHelper helper) {
        }
    }
}
