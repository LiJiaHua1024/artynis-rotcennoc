package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.SnowGolem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0828: {@code net/minecraft/world/entity/animal/SnowGolem#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/SnowGolem.java.patch#4.1}:
 * Forge disables inline shears handling in {@code mobInteract} ({@code if (false && ...)}) in favor of {@code onSheared}.
 */
public final class Q0828Scenario implements QuestionScenario {
    private static final class ExposedSnowGolem extends SnowGolem {
        ExposedSnowGolem(ServerLevel level) {
            super(EntityType.SNOW_GOLEM, level);
        }

        InteractionResult callMobInteract(Player player, InteractionHand hand) {
            return super.mobInteract(player, hand);
        }
    }

    @Override
    public String questionId() {
        return "Q0828";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0828Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ExposedSnowGolem golem = new ExposedSnowGolem(level);
        golem.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        golem.setPumpkin(true);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));

        try {
            InteractionResult result = golem.callMobInteract(player, InteractionHand.MAIN_HAND);
            int droppedCount = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX).size();
            JsonObject out = new JsonObject();
            out.addProperty("result", result.name());
            out.addProperty("hasPumpkinAfter", golem.hasPumpkin());
            out.addProperty("shearsDamageAfter", player.getItemInHand(InteractionHand.MAIN_HAND).getDamageValue());
            out.addProperty("droppedCount", droppedCount);
            ctx.recordReturn("SnowGolem.mobInteract", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            golem.discard();
            for (ItemEntity ie : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                ie.discard();
            }
            QuestionArena.clearArena(level);
        }
    }
}
