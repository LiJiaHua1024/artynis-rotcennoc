package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.BonemealEvent;

/**
 * Q1017: {@code net/minecraft/world/item/BoneMealItem#m_6225_} (useOn).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BoneMealItem.java.patch#1.1}:
 * forwards {@code context.getPlayer()} into {@code applyBonemeal} instead of using {@code FakePlayerFactory}.
 */
public final class Q1017Scenario implements QuestionScenario {
    private static final BlockPos GRASS_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q1017";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1017Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        level.setBlock(GRASS_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BonemealEvent event) -> {
                if (!GRASS_POS.equals(event.getPos())) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("playerName",
                        event.getEntity() == null ? "null" : event.getEntity().getGameProfile().getName());
                ctx.recordEvent("BonemealEvent", data);
                event.setCanceled(true);
            });

            ItemStack boneMeal = new ItemStack(Items.BONE_MEAL, 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, boneMeal);
            BlockHitResult hit = new BlockHitResult(
                    new Vec3(GRASS_POS.getX() + 0.5D, GRASS_POS.getY() + 1.0D, GRASS_POS.getZ() + 0.5D),
                    Direction.UP, GRASS_POS, false);
            InteractionResult res = Items.BONE_MEAL.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));

            JsonObject out = new JsonObject();
            out.addProperty("result", res.name());
            ctx.recordReturn("BoneMealItem.useOn", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(GRASS_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }
}
