package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test driver (D15) that deterministically executes all 6 R1-R6 scenarios once the
 * dedicated server starts, records observable outcomes to JSON, and shuts the server down cleanly.
 */
public final class FabricAdaptRulesMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-adapt-rules-test");
    private static final String OUT_PATH = System.getProperty("artynis.adapt.rulesOut", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);

    private static volatile String r1Result = "";
    private static volatile int r1WheatAge = -1;
    private static volatile float r2HealthAfter = -1.0F;
    private static volatile boolean r3PlacedWater = false;
    private static volatile double r4MotionLen = -1.0D;
    private static volatile String r5Result = "";
    private static volatile boolean r5Stripped = false;
    private static volatile boolean r6Removed = false;
    private static volatile int r6Age = -1;
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricAdaptRulesMod::writeReportOnce, "AdaptRules-Report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;

        try {
            ServerLevel level = server.overworld();
            AdaptRulesState.ACTIVE.set(true);

            // R1: BoneMealItem#useOn on wheat crop
            BlockPos farmPos = new BlockPos(0, 70, 0);
            BlockPos cropPos = farmPos.above();
            level.setBlock(farmPos, Blocks.FARMLAND.defaultBlockState(), 3);
            level.setBlock(cropPos, Blocks.WHEAT.defaultBlockState(), 3);
            FakePlayer fp1 = FakePlayer.get(level);
            ItemStack boneMeal = new ItemStack(Items.BONE_MEAL, 4);
            fp1.setItemInHand(InteractionHand.MAIN_HAND, boneMeal);
            BlockHitResult hit1 = new BlockHitResult(Vec3.atCenterOf(cropPos), Direction.UP, cropPos, false);
            InteractionResult res1 = Items.BONE_MEAL.useOn(new UseOnContext(fp1, InteractionHand.MAIN_HAND, hit1));
            r1Result = res1.name();
            r1WheatAge = level.getBlockState(cropPos).getValue(CropBlock.AGE);

            // R2: LivingEntity#heal on damaged pig
            Pig pig = EntityType.PIG.create(level);
            if (pig == null) throw new IllegalStateException("Failed to create Pig");
            pig.moveTo(4.5D, 72.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(pig);
            pig.setHealth(5.0F);
            pig.heal(4.0F);
            r2HealthAfter = pig.getHealth();

            // R3: 4-parameter BucketItem#emptyContents placing water
            BlockPos waterPos = new BlockPos(8, 72, 0);
            level.setBlock(waterPos, Blocks.AIR.defaultBlockState(), 3);
            boolean r3Emptied = ((BucketItem) Items.WATER_BUCKET).emptyContents(null, level, waterPos, null);
            r3PlacedWater = r3Emptied && level.getBlockState(waterPos).is(Blocks.WATER);

            // R4: LivingEntity#knockback on cow (0 knockback resistance)
            Cow cow = EntityType.COW.create(level);
            if (cow == null) throw new IllegalStateException("Failed to create Cow");
            cow.moveTo(12.5D, 72.0D, 0.5D, 0.0F, 0.0F);
            cow.setDeltaMovement(0.0D, 0.0D, 0.0D);
            level.addFreshEntity(cow);
            cow.knockback(0.5D, 1.0D, 0.0D);
            r4MotionLen = cow.getDeltaMovement().length();

            // R5: AxeItem#useOn stripping oak log
            BlockPos logPos = new BlockPos(16, 70, 0);
            level.setBlock(logPos, Blocks.OAK_LOG.defaultBlockState(), 3);
            FakePlayer fp5 = FakePlayer.get(level);
            ItemStack axe = new ItemStack(Items.IRON_AXE);
            fp5.setItemInHand(InteractionHand.MAIN_HAND, axe);
            BlockHitResult hit5 = new BlockHitResult(Vec3.atCenterOf(logPos), Direction.UP, logPos, false);
            InteractionResult res5 = Items.IRON_AXE.useOn(new UseOnContext(fp5, InteractionHand.MAIN_HAND, hit5));
            r5Result = res5.name();
            r5Stripped = level.getBlockState(logPos).is(Blocks.STRIPPED_OAK_LOG);

            // R6: ItemEntity#tick with shortened lifespan (6000 -> 5)
            ItemEntity item = new ItemEntity(level, 20.5D, 72.0D, 0.5D, new ItemStack(Items.STONE));
            for (int i = 0; i < 6 && !item.isRemoved(); i++) {
                item.tick();
            }
            r6Removed = item.isRemoved();
            r6Age = item.getAge();

            AdaptRulesState.ACTIVE.set(false);
            LOGGER.info(
                    "[ADAPT-RULES] Done: r1={} age={} | r2={} hp={} | r3={} water={} pos={} | r4={} vecLen={} | r5={} stripped={} | r6={} removed={} age={}",
                    AdaptRulesState.R1_HITS.get(), r1WheatAge,
                    AdaptRulesState.R2_HITS.get(), r2HealthAfter,
                    AdaptRulesState.R3_HITS.get(), r3PlacedWater, AdaptRulesState.r3SawWaterPos,
                    AdaptRulesState.R4_HITS.get(), AdaptRulesState.r4CapturedVec31Len,
                    AdaptRulesState.R5_HITS.get(), r5Stripped,
                    AdaptRulesState.R6_HITS.get(), r6Removed, r6Age
            );
        } catch (Throwable t) {
            AdaptRulesState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[ADAPT-RULES] Scenario execution failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        boolean r1Ok = AdaptRulesState.R1_HITS.get() == 1 && "CONSUME".equals(r1Result) && r1WheatAge > 0;
        boolean r2Ok = AdaptRulesState.R2_HITS.get() == 1 && Math.abs(r2HealthAfter - 9.0F) < 0.01F && Math.abs(AdaptRulesState.r2LastAmount - 4.0F) < 0.01F;
        boolean r3Ok = r3PlacedWater && AdaptRulesState.R3_HITS.get() == 1 && AdaptRulesState.r3SawWaterPos;
        boolean r4Ok = AdaptRulesState.R4_HITS.get() == 1 && Math.abs(AdaptRulesState.r4CapturedVec31Len - 0.5D) < 0.01D && r4MotionLen > 0.1D;
        boolean r5Ok = AdaptRulesState.R5_HITS.get() == 1 && "CONSUME".equals(r5Result) && r5Stripped;
        boolean r6Ok = AdaptRulesState.R6_HITS.get() >= 1 && r6Removed && r6Age == 5;
        boolean passed = failureReason.isEmpty() && r1Ok && r2Ok && r3Ok && r4Ok && r5Ok && r6Ok;

        String json = "{\n"
                + "  \"passed\": " + passed + ",\n"
                + "  \"failure_reason\": " + jsonStr(failureReason) + ",\n"
                + "  \"r1\": {\"ok\": " + r1Ok + ", \"hits\": " + AdaptRulesState.R1_HITS.get() + ", \"result\": " + jsonStr(r1Result) + ", \"wheat_age\": " + r1WheatAge + "},\n"
                + "  \"r2\": {\"ok\": " + r2Ok + ", \"hits\": " + AdaptRulesState.R2_HITS.get() + ", \"health_after\": " + r2HealthAfter + ", \"last_amount\": " + AdaptRulesState.r2LastAmount + "},\n"
                + "  \"r3\": {\"ok\": " + r3Ok + ", \"hits\": " + AdaptRulesState.R3_HITS.get() + ", \"placed_water\": " + r3PlacedWater + ", \"saw_water_pos\": " + AdaptRulesState.r3SawWaterPos + "},\n"
                + "  \"r4\": {\"ok\": " + r4Ok + ", \"hits\": " + AdaptRulesState.R4_HITS.get() + ", \"captured_vec31_len\": " + AdaptRulesState.r4CapturedVec31Len + ", \"motion_len\": " + r4MotionLen + "},\n"
                + "  \"r5\": {\"ok\": " + r5Ok + ", \"hits\": " + AdaptRulesState.R5_HITS.get() + ", \"result\": " + jsonStr(r5Result) + ", \"stripped\": " + r5Stripped + "},\n"
                + "  \"r6\": {\"ok\": " + r6Ok + ", \"hits\": " + AdaptRulesState.R6_HITS.get() + ", \"removed\": " + r6Removed + ", \"age\": " + r6Age + "}\n"
                + "}\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[ADAPT-RULES] Failed writing report to {}", OUT_PATH, e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
