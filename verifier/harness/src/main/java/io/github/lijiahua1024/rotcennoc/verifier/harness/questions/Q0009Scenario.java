package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.math.Transformation;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Q0009: {@code com/mojang/math/Transformation#<init>}.
 *
 * <p>Covers {@code patches/com/mojang/math/Transformation.java.patch#2.1}:
 * lazy {@code normalTransform} matrix computation returned by {@code getNormalMatrix()}.
 */
public final class Q0009Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0009";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Transformation scaled = new Transformation(
                new Vector3f(1.0F, 2.0F, 3.0F),
                new Quaternionf().rotationY((float) (Math.PI / 2.0D)),
                new Vector3f(2.0F, 4.0F, 1.0F),
                new Quaternionf()
        );
        Matrix3f first = scaled.getNormalMatrix();
        Matrix3f second = scaled.getNormalMatrix();
        record(ctx, "scaled_rotated_first", first);
        record(ctx, "scaled_rotated_cached", second);
        record(ctx, "identity", Transformation.identity().getNormalMatrix());
    }

    private static void record(ScenarioContext ctx, String caseName, Matrix3f m) {
        JsonArray entries = new JsonArray();
        entries.add(NbtJson.f(m.m00()));
        entries.add(NbtJson.f(m.m01()));
        entries.add(NbtJson.f(m.m02()));
        entries.add(NbtJson.f(m.m10()));
        entries.add(NbtJson.f(m.m11()));
        entries.add(NbtJson.f(m.m12()));
        entries.add(NbtJson.f(m.m20()));
        entries.add(NbtJson.f(m.m21()));
        entries.add(NbtJson.f(m.m22()));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("normalMatrix", entries);
        ctx.recordReturn("Transformation.getNormalMatrix", out);
    }
}
