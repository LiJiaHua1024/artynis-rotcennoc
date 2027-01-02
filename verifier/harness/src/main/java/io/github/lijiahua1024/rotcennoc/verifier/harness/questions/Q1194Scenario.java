package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.client.extensions.common.IClientBlockExtensions;

import java.util.function.Consumer;

/**
 * Q1194: {@code net/minecraft/world/level/block/Block#<init>}.
 *
 * <p>Covers {@code Block.java.patch#2.1}: {@code initClient();} called at the end of {@link Block}
 * constructor. On a dedicated server {@code initClient()} checks {@code FMLEnvironment.dist == Dist.CLIENT},
 * so this scenario verifies whether the call is observable on the server judge.
 */
public final class Q1194Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1194";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] initCalls = new int[]{0};
        Block customBlock = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
            @Override
            public void initializeClient(Consumer<IClientBlockExtensions> consumer) {
                initCalls[0]++;
                consumer.accept(new IClientBlockExtensions() {
                });
            }
        };

        JsonObject out = new JsonObject();
        out.addProperty("initializeClientCalls", initCalls[0]);
        out.addProperty("hasRenderProperties", customBlock.getRenderPropertiesInternal() != null);
        ctx.recordReturn("Block.init", out);
    }
}
