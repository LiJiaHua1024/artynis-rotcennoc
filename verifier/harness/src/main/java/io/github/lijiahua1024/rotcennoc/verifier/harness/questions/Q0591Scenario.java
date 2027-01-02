package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.GameType;

/**
 * Q0591: {@code net/minecraft/server/level/ServerPlayer#m_9213_} (setCamera).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#15.1}:
 * unwrapping {@code PartEntity<?>} to its parent entity when setting the spectator camera target.
 */
public final class Q0591Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0591";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0591Player", QuestionArena.ORIGIN, GameType.SPECTATOR, ctx);
        EnderDragon dragon = new EnderDragon(EntityType.ENDER_DRAGON, level);
        Pig pig = new Pig(EntityType.PIG, level);
        try {
            EnderDragonPart part = dragon.getSubEntities()[0];

            player.setCamera(part);
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "dragon_part");
            out1.addProperty("cameraIsDragon", player.getCamera() == dragon);
            out1.addProperty("cameraIsPart", player.getCamera() == part);
            ctx.recordReturn("ServerPlayer.setCamera", out1);

            player.setCamera(pig);
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "normal_pig");
            out2.addProperty("cameraIsPig", player.getCamera() == pig);
            ctx.recordReturn("ServerPlayer.setCamera", out2);

            player.setCamera(null);
            JsonObject out3 = new JsonObject();
            out3.addProperty("case", "null_self");
            out3.addProperty("cameraIsSelf", player.getCamera() == player);
            ctx.recordReturn("ServerPlayer.setCamera", out3);
        } finally {
            player.setCamera(null);
            dragon.discard();
            pig.discard();
        }
    }
}
