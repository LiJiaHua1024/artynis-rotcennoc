package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.BreakDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.List;

/**
 * Q0787: {@code net/minecraft/world/entity/ai/goal/BreakDoorGoal#m_8036_} (canUse).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/goal/BreakDoorGoal.java.patch#1.1}:
 * replacing {@code level.getGameRules().getBoolean(RULE_MOBGRIEFING)} with
 * {@code ForgeHooks.canEntityDestroy(level, doorPos, mob)}.
 */
public final class Q0787Scenario implements QuestionScenario {
    private static final BlockPos DOOR_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0787";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final Zombie[] zombieHolder = new Zombie[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (zombieHolder[0] == null || event.getEntity() != zombieHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            // Build a narrow stone doorway so pathfinding goes straight through DOOR_POS.
            BlockState doorBase = Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, Direction.SOUTH)
                    .setValue(DoorBlock.OPEN, false);
            level.setBlock(DOOR_POS, doorBase.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 3);
            level.setBlock(DOOR_POS.above(), doorBase.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 3);
            for (BlockPos wall : new BlockPos[]{
                    DOOR_POS.east(), DOOR_POS.east().above(),
                    DOOR_POS.west(), DOOR_POS.west().above()}) {
                level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
            }

            Zombie zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) {
                throw new IllegalStateException("Failed to create Zombie");
            }
            zombieHolder[0] = zombie;
            zombie.setPos(DOOR_POS.getX() + 0.5, DOOR_POS.getY(), DOOR_POS.getZ() - 0.8);
            zombie.setNoAi(true);
            zombie.setNoGravity(true);
            zombie.setCanBreakDoors(true);
            if (zombie.getNavigation() instanceof GroundPathNavigation nav) {
                nav.setCanOpenDoors(true);
                nav.setCanPassDoors(true);
            }
            level.addFreshEntity(zombie);
            BreakDoorGoal goal = new BreakDoorGoal(zombie, difficulty -> true);

            zombie.horizontalCollision = true;

            runCase(ctx, server, rules, goal, zombie, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT);
            runCase(ctx, server, rules, goal, zombie, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY);
            runCase(ctx, server, rules, goal, zombie, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW);
            runCase(ctx, server, rules, goal, zombie, griefResult, currentCase,
                    "rule_false_default", false, Event.Result.DEFAULT);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (zombieHolder[0] != null && !zombieHolder[0].isRemoved()) {
                zombieHolder[0].discard();
            }
            for (BlockPos p : new BlockPos[]{
                    DOOR_POS, DOOR_POS.above(),
                    DOOR_POS.east(), DOOR_POS.east().above(),
                    DOOR_POS.west(), DOOR_POS.west().above()}) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, GameRules rules,
                                BreakDoorGoal goal, Zombie zombie,
                                Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result) {
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        Path forcedPath = new Path(List.of(
                new Node(DOOR_POS.getX(), DOOR_POS.getY(), DOOR_POS.getZ() - 1),
                new Node(DOOR_POS.getX(), DOOR_POS.getY(), DOOR_POS.getZ()),
                new Node(DOOR_POS.getX(), DOOR_POS.getY(), DOOR_POS.getZ() + 1)
        ), DOOR_POS.south(), true);
        zombie.getNavigation().moveTo(forcedPath, 1.0);
        zombie.horizontalCollision = true;
        boolean canUse = goal.canUse();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasPath", zombie.getNavigation().getPath() != null);
        out.addProperty("canUse", canUse);
        ctx.recordReturn("BreakDoorGoal.canUse", out);
    }
}
