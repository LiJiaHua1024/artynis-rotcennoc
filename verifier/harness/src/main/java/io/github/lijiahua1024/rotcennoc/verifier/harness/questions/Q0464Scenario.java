package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.ResourceLocationException;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.StructureUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q0464: {@code net/minecraft/gametest/framework/StructureUtils#getStructureTemplate}.
 *
 * <p>Covers {@code StructureUtils.java.patch#1.1}: stripping the namespace via
 * {@code new ResourceLocation(name).getPath() + ".snbt"} instead of {@code name + ".snbt"} when
 * looking up missing test structure files. Invoked via public {@link StructureUtils#spawnStructure}.
 */
public final class Q0464Scenario implements QuestionScenario {
    private static final ResourceLocation PRESENT_ID = new ResourceLocation(TestMod.MOD_ID, "q0464_present");

    @Override
    public String questionId() {
        return "Q0464";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(pos);

        try {
            // Case 1: template present in StructureTemplateManager (optional.isPresent() == true).
            level.getStructureManager().getOrCreate(PRESENT_ID);
            runCase(ctx, level, pos, "present_template", PRESENT_ID.toString());

            // Case 2: missing template with namespace (catches #1.1 via message containing namespace prefix).
            runCase(ctx, level, pos, "missing_namespaced", TestMod.MOD_ID + ":q0464_missing");

            // Case 3: missing template without namespace.
            runCase(ctx, level, pos, "missing_plain", "q0464_plain_missing");
        } finally {
            level.getStructureManager().remove(PRESENT_ID);
            level.setBlock(pos, prev, 2);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, BlockPos pos, String caseName, String templateName) {
        boolean threw = false;
        boolean rlException = false;
        boolean msgHasNamespaceColon = false;
        boolean msgHasBaseName = false;
        boolean spawned = false;
        String baseName = templateName.contains(":") ? templateName.substring(templateName.indexOf(':') + 1) : templateName;
        try {
            StructureBlockEntity be = StructureUtils.spawnStructure(templateName, pos, Rotation.NONE, 2, level, false);
            spawned = be != null;
        } catch (ResourceLocationException ex) {
            threw = true;
            rlException = true;
        } catch (RuntimeException ex) {
            threw = true;
            String msg = ex.getMessage();
            msgHasNamespaceColon = msg != null && msg.contains(TestMod.MOD_ID + ":");
            msgHasBaseName = msg != null && msg.contains(baseName);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("spawned", spawned);
        out.addProperty("threw", threw);
        out.addProperty("rlException", rlException);
        out.addProperty("msgHasNamespaceColon", msgHasNamespaceColon);
        out.addProperty("msgHasBaseName", msgHasBaseName);
        ctx.recordReturn("StructureUtils.getStructureTemplate", out);
    }
}
