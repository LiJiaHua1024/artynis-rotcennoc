package io.github.lijiahua1024.rotcennoc.testmods.rangedbow;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricRangedBowTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_rangedbow";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel level = server.overworld();
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (done) {
                return;
            }
            ticks++;
            if (ticks < PROBE_TICK) {
                return;
            }
            done = true;
            runProbe(server, outProp);
        });
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        Skeleton skeleton = null;
        Pig target = null;
        try {
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            skeleton = EntityType.SKELETON.create(level);
            target = EntityType.PIG.create(level);
            if (skeleton == null || target == null) {
                throw new IllegalStateException("failed to create skeleton/pig");
            }
            skeleton.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            target.setPos(BASE.getX() + 3.5, BASE.getY(), BASE.getZ() + 0.5);
            skeleton.setNoAi(true);
            target.setNoAi(true);
            level.addFreshEntity(skeleton);
            level.addFreshEntity(target);
            skeleton.setTarget(target);
            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));

            RangedBowProbeState.reset();
            RangedBowAttackGoal<Skeleton> goal = new RangedBowAttackGoal<>(skeleton, 1.0D, 20, 15.0F);
            boolean canUse = goal.canUse();
            for (int i = 0; i < 30; i++) {
                goal.tick();
            }
            int lookAtCalls = RangedBowProbeState.lookAtCalls;
            InteractionHand usedHand = skeleton.getUsedItemHand();
            root.addProperty("can_use", canUse);
            root.addProperty("look_at_calls", lookAtCalls);
            root.addProperty("used_hand", String.valueOf(usedHand));
            boolean ok = canUse && lookAtCalls >= 1 && usedHand == InteractionHand.MAIN_HAND;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[RANGEDBOW-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[RANGEDBOW-FABRIC] Failed executing Fabric rangedbow test", t);
            writeError(outProp, t);
        } finally {
            RangedBowProbeState.reset();
            if (skeleton != null) {
                skeleton.discard();
            }
            if (target != null) {
                target.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void write(String outProp, JsonObject root) throws Exception {
        Path outPath = Path.of(outProp);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8);
    }

    private static void writeError(String outProp, Throwable t) {
        try {
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
