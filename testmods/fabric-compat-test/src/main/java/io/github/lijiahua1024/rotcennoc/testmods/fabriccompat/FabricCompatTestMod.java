package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test driver (D15, Task 18 Criterion 1) deterministically exercising four scenarios
 * corresponding to the four D30 declarative rules + code SPI:
 *   S1 (retarget_injection): FarmBlock#fallOn trample injection
 *   S2 (skip_injection + code SPI): LivingEntity#isBlocking treats BowItem as blocking
 *   S3 (keep_vanilla): LivingEntity#onClimbable invokes trapdoorUsableAsLadder
 *   S4 (rename): Entity mixin helper method colliding with Forge's Entity#canUpdate()Z
 */
public final class FabricCompatTestMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-compat-test");
    private static final String OUT_PATH = System.getProperty("artynis.compat.testOut", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);

    private static volatile boolean s1TurnedToDirt = false;
    private static volatile boolean s2BowBlocking = false;
    private static volatile boolean s2ShieldBlocking = false;
    private static volatile boolean s2AppleBlocking = true;
    private static volatile boolean s3OnClimbable = false;
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricCompatTestMod::writeReportOnce, "CompatTest-Report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;

        try {
            ServerLevel level = server.overworld();
            CompatTestState.ACTIVE.set(true);

            // S1: FarmBlock#fallOn (retarget_injection)
            BlockPos farmPos = new BlockPos(0, 70, 0);
            BlockState farmland = Blocks.FARMLAND.defaultBlockState();
            level.setBlock(farmPos, farmland, 3);
            Cow cow = EntityType.COW.create(level);
            if (cow == null) throw new IllegalStateException("Failed to create Cow");
            cow.moveTo(0.5D, 71.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(cow);
            Blocks.FARMLAND.fallOn(level, farmland, farmPos, cow, 5.0F);
            s1TurnedToDirt = level.getBlockState(farmPos).is(Blocks.DIRT);

            // S2: LivingEntity#isBlocking (skip_injection + CompatAdapter/CompatClassTransformer/CompatHooks)
            Pig blocker = EntityType.PIG.create(level);
            if (blocker == null) throw new IllegalStateException("Failed to create Pig (S2)");
            blocker.setNoAi(true);
            blocker.moveTo(4.5D, 72.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(blocker);

            blocker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            blocker.startUsingItem(InteractionHand.MAIN_HAND);
            for (int i = 0; i < 6; i++) blocker.tick();
            s2BowBlocking = blocker.isBlocking();
            blocker.stopUsingItem();

            blocker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
            blocker.startUsingItem(InteractionHand.MAIN_HAND);
            for (int i = 0; i < 6; i++) blocker.tick();
            s2ShieldBlocking = blocker.isBlocking();
            blocker.stopUsingItem();

            blocker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
            blocker.startUsingItem(InteractionHand.MAIN_HAND);
            for (int i = 0; i < 6; i++) blocker.tick();
            s2AppleBlocking = blocker.isBlocking();
            blocker.stopUsingItem();

            // S3: LivingEntity#onClimbable -> trapdoorUsableAsLadder (keep_vanilla)
            BlockPos wallPos = new BlockPos(10, 70, 1);
            BlockPos ladderPos = new BlockPos(10, 70, 0);
            BlockPos trapdoorPos = new BlockPos(10, 71, 0);
            level.setBlock(wallPos, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(wallPos.above(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(ladderPos, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH), 3);
            level.setBlock(
                    trapdoorPos,
                    Blocks.OAK_TRAPDOOR.defaultBlockState()
                            .setValue(TrapDoorBlock.OPEN, true)
                            .setValue(TrapDoorBlock.FACING, Direction.NORTH),
                    3
            );
            Pig climber = EntityType.PIG.create(level);
            if (climber == null) throw new IllegalStateException("Failed to create Pig (S3)");
            climber.setNoAi(true);
            climber.moveTo(10.5D, 71.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(climber);
            s3OnClimbable = climber.onClimbable();

            // S4: Entity colliding private helper canUpdate()Z called from isSprinting (rename)
            cow.isSprinting();

            CompatTestState.ACTIVE.set(false);
            LOGGER.info(
                    "[COMPAT-TEST] Done: s1(hits={},dirt={}) | s2(bow={},shield={},apple={}) | s3(hits={},climb={}) | s4(hits={})",
                    CompatTestState.S1_RETARGET_HITS.get(), s1TurnedToDirt,
                    s2BowBlocking, s2ShieldBlocking, s2AppleBlocking,
                    CompatTestState.S3_KEEP_VANILLA_HITS.get(), s3OnClimbable,
                    CompatTestState.S4_RENAME_HITS.get()
            );
        } catch (Throwable t) {
            CompatTestState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[COMPAT-TEST] Scenario execution failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        boolean s1Ok = CompatTestState.S1_RETARGET_HITS.get() == 1 && s1TurnedToDirt;
        boolean s2Ok = s2BowBlocking && s2ShieldBlocking && !s2AppleBlocking;
        boolean s3Ok = CompatTestState.S3_KEEP_VANILLA_HITS.get() == 1 && s3OnClimbable;
        boolean s4Ok = CompatTestState.S4_RENAME_HITS.get() >= 1;
        boolean passed = failureReason.isEmpty() && s1Ok && s2Ok && s3Ok && s4Ok;

        String json = "{\n"
                + "  \"passed\": " + passed + ",\n"
                + "  \"failure_reason\": " + jsonStr(failureReason) + ",\n"
                + "  \"s1_retarget\": {\"ok\": " + s1Ok + ", \"hits\": " + CompatTestState.S1_RETARGET_HITS.get() + ", \"turned_to_dirt\": " + s1TurnedToDirt + "},\n"
                + "  \"s2_skip_and_spi\": {\"ok\": " + s2Ok + ", \"bow_blocking\": " + s2BowBlocking + ", \"shield_blocking\": " + s2ShieldBlocking + ", \"apple_blocking\": " + s2AppleBlocking + "},\n"
                + "  \"s3_keep_vanilla\": {\"ok\": " + s3Ok + ", \"hits\": " + CompatTestState.S3_KEEP_VANILLA_HITS.get() + ", \"on_climbable\": " + s3OnClimbable + "},\n"
                + "  \"s4_rename\": {\"ok\": " + s4Ok + ", \"hits\": " + CompatTestState.S4_RENAME_HITS.get() + "}\n"
                + "}\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[COMPAT-TEST] Failed writing report to {}", OUT_PATH, e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
