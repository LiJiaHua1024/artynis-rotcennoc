package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0462: {@code net/minecraft/gametest/framework/GameTestRegistry#m_177519_} (turnMethodIntoConsumer).
 *
 * <p>Covers {@code patches/net/minecraft/gametest/framework/GameTestRegistry.java.patch#4.1}:
 * skipping {@code newInstance()} for {@code static} {@code @GameTest} methods.
 */
public final class Q0462Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0462";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameTestRegistry.register(StaticHolder.class);
        GameTestRegistry.register(InstanceHolder.class);

        TestFunction staticFn = findTest("staticholder.q0462statictest");
        TestFunction instanceFn = findTest("instanceholder.q0462instancetest");

        recordInvoke(ctx, "static_private_ctor", staticFn);
        recordInvoke(ctx, "instance_public_ctor", instanceFn);
    }

    private static TestFunction findTest(String name) {
        for (TestFunction fn : GameTestRegistry.getAllTestFunctions()) {
            if (fn.getTestName().equals(name)) {
                return fn;
            }
        }
        throw new IllegalStateException("TestFunction not registered: " + name);
    }

    private static void recordInvoke(ScenarioContext ctx, String caseName, TestFunction fn) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            fn.run(null);
            out.addProperty("threw", false);
        } catch (RuntimeException e) {
            out.addProperty("threw", true);
            out.addProperty("exceptionType", e.getClass().getName());
            out.addProperty("message", e.getMessage() == null ? "" : e.getMessage());
            Throwable cause = e.getCause();
            out.addProperty("causeType", cause == null ? "none" : cause.getClass().getName());
        }
        ctx.recordReturn("GameTestRegistry.turnMethodIntoConsumer", out);
    }

    public static final class StaticHolder {
        private StaticHolder() {
        }

        @GameTest(template = "empty")
        public static void q0462StaticTest(GameTestHelper helper) {
            throw new IllegalStateException("q0462_static_ran");
        }
    }

    public static final class InstanceHolder {
        public InstanceHolder() {
        }

        @GameTest(template = "empty")
        public void q0462InstanceTest(GameTestHelper helper) {
            throw new IllegalStateException("q0462_instance_ran");
        }
    }
}
