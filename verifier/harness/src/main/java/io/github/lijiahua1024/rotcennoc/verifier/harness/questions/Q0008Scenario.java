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
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Q0008: {@code com/mojang/math/Transformation#<init>(Lorg/joml/Matrix4f;)V}.
 *
 * <p>Covers {@code patches/com/mojang/math/Transformation.java.patch#2.1} as attributed to
 * {@code Transformation#<init>(Matrix4f)}: initializes {@code normalTransform = null} before lazy
 * computation in {@code getNormalMatrix()}.
 */
public final class Q0008Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0008";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        recordTransform(ctx, "identity", new Matrix4f());

        Matrix4f nonUniform = new Matrix4f()
                .translate(1.0f, 2.0f, 3.0f)
                .rotateY((float) (Math.PI / 2.0))
                .scale(2.0f, 3.0f, 4.0f);
        recordTransform(ctx, "non_uniform_trs", nonUniform);
    }

    private static void recordTransform(ScenarioContext ctx, String caseName, Matrix4f matrix) {
        Transformation transformation = new Transformation(matrix);
        Matrix3f normal1 = transformation.getNormalMatrix();
        Matrix3f normal2 = transformation.getNormalMatrix();
        Vector3f normalVec = new Vector3f(1.0f, 0.5f, -0.25f);
        transformation.transformNormal(normalVec);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("cachedSameInstance", normal1 == normal2);
        JsonArray elems = new JsonArray();
        elems.add(NbtJson.f(normal1.m00()));
        elems.add(NbtJson.f(normal1.m01()));
        elems.add(NbtJson.f(normal1.m02()));
        elems.add(NbtJson.f(normal1.m10()));
        elems.add(NbtJson.f(normal1.m11()));
        elems.add(NbtJson.f(normal1.m12()));
        elems.add(NbtJson.f(normal1.m20()));
        elems.add(NbtJson.f(normal1.m21()));
        elems.add(NbtJson.f(normal1.m22()));
        out.add("normalMatrix", elems);

        JsonArray vec = new JsonArray();
        vec.add(NbtJson.f(normalVec.x));
        vec.add(NbtJson.f(normalVec.y));
        vec.add(NbtJson.f(normalVec.z));
        out.add("transformedNormal", vec);
        ctx.recordReturn("Transformation.init", out);
    }
}
