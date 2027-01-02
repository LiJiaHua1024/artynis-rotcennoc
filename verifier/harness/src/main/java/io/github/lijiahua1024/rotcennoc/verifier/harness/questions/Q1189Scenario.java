package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1189: {@code net/minecraft/world/level/block/BeehiveBlock#m_49649_} (angerNearbyBees).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BeehiveBlock.java.patch#2.1}:
 * {@code if (list1.isEmpty()) return;} guarding against {@code random.nextInt(0)} when
 * nearby bees exist but no players are present in the level's entity map.
 */
public final class Q1189Scenario implements QuestionScenario {
    private static final BlockPos HIVE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1189";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1189Player", HIVE_POS.east(), GameType.SURVIVAL, ctx);
        Bee bee = null;
        boolean playerAddedToLevel = false;

        try {
            level.setBlock(HIVE_POS, Blocks.BEEHIVE.defaultBlockState(), 3);
            BlockState hiveState = level.getBlockState(HIVE_POS);
            BlockEntity hiveBe = level.getBlockEntity(HIVE_POS);

            bee = EntityType.BEE.create(level);
            if (bee == null) {
                throw new IllegalStateException("Failed to create Bee");
            }
            bee.setPos(HIVE_POS.getX() + 0.5, HIVE_POS.getY() + 1.5, HIVE_POS.getZ() + 0.5);
            bee.setNoAi(true);
            bee.setNoGravity(true);
            level.addFreshEntity(bee);

            // Case 1 (list1.isEmpty() == true): player is not registered in level entity list.
            // On Forge, angerNearbyBees returns cleanly; on revert, random.nextInt(0) throws IllegalArgumentException.
            bee.setTarget(null);
            String outcomeNoPlayer = "ok";
            try {
                Blocks.BEEHIVE.playerDestroy(level, player, HIVE_POS, hiveState, hiveBe, ItemStack.EMPTY);
            } catch (Exception e) {
                outcomeNoPlayer = "exception:" + e.getClass().getSimpleName();
            }
            recordCase(ctx, "no_nearby_players", outcomeNoPlayer, bee.getTarget() != null,
                    bee.getTarget() == player);
            clearDroppedItems(level);

            // Case 2 (list1.isEmpty() == false): register player in level so angerNearbyBees targets them.
            level.addNewPlayer(player);
            playerAddedToLevel = true;
            bee.setTarget(null);
            String outcomeWithPlayer = "ok";
            try {
                Blocks.BEEHIVE.playerDestroy(level, player, HIVE_POS, hiveState, hiveBe, ItemStack.EMPTY);
            } catch (Exception e) {
                outcomeWithPlayer = "exception:" + e.getClass().getSimpleName();
            }
            recordCase(ctx, "one_nearby_player", outcomeWithPlayer, bee.getTarget() != null,
                    bee.getTarget() == player);
            clearDroppedItems(level);
        } finally {
            if (playerAddedToLevel) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            if (bee != null && !bee.isRemoved()) {
                bee.discard();
            }
            clearDroppedItems(level);
            level.setBlock(HIVE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void clearDroppedItems(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, String outcome,
                                   boolean hasTarget, boolean targetedPlayer) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("outcome", outcome);
        out.addProperty("hasTarget", hasTarget);
        out.addProperty("targetedPlayer", targetedPlayer);
        ctx.recordReturn("BeehiveBlock.angerNearbyBees", out);
    }
}
