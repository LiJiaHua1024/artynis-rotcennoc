package io.github.lijiahua1024.rotcennoc.testmods.projectile;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 projectile conflict group.
 * Its mixins mimic the conflicting mods' impact-interrupt injections on
 * AbstractHurtingProjectile.tick (puzzles-lib LOAD handler) and
 * ThrowableProjectile.tick (cobblemon-style STORE handler); removing either handler must
 * change the recorded probe results.
 */
public final class FabricProjectileTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_projectile";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        BlockPos wallPos = new BlockPos(1400, 100, 1402);
        BlockPos firePos = new BlockPos(1400, 100, 1401);
        try {
            level.setBlock(wallPos, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);

            ProjectileProbeState.interrupt = false;
            boolean snowballNormalRemoved = runSnowball(level);
            ProjectileProbeState.interrupt = true;
            boolean snowballInterruptRemoved = runSnowball(level);

            ProjectileProbeState.interrupt = false;
            boolean fireballNormalRemoved = runSmallFireball(level);
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);
            ProjectileProbeState.interrupt = true;
            boolean fireballInterruptRemoved = runSmallFireball(level);
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);

            root.addProperty("snowball_normal_removed", snowballNormalRemoved);
            root.addProperty("snowball_interrupt_removed", snowballInterruptRemoved);
            root.addProperty("small_fireball_normal_removed", fireballNormalRemoved);
            root.addProperty("small_fireball_interrupt_removed", fireballInterruptRemoved);
            root.addProperty("ok", snowballNormalRemoved && !snowballInterruptRemoved
                    && fireballNormalRemoved && !fireballInterruptRemoved);

            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[PROJECTILE-FABRIC] Wrote report -> {}", outPath);
        } catch (Throwable t) {
            LOGGER.error("[PROJECTILE-FABRIC] Failed executing Fabric projectile test", t);
            try {
                JsonObject err = new JsonObject();
                err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
                Path outPath = Path.of(outProp);
                if (outPath.getParent() != null) {
                    Files.createDirectories(outPath.getParent());
                }
                Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                // Best-effort error file write before halt.
            }
        } finally {
            ProjectileProbeState.interrupt = false;
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(wallPos, Blocks.AIR.defaultBlockState(), 3);
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static boolean runSnowball(ServerLevel level) {
        Snowball snowball = EntityType.SNOWBALL.create(level);
        if (snowball == null) {
            throw new IllegalStateException("failed to create snowball");
        }
        snowball.setPos(1400.5, 100.5, 1400.5);
        snowball.setNoGravity(true);
        snowball.setDeltaMovement(0.0, 0.0, 0.6);
        level.addFreshEntity(snowball);
        for (int i = 0; i < 10 && !snowball.isRemoved(); i++) {
            snowball.tick();
        }
        boolean removed = snowball.isRemoved();
        if (!removed) {
            snowball.discard();
        }
        return removed;
    }

    private static boolean runSmallFireball(ServerLevel level) {
        SmallFireball fireball = EntityType.SMALL_FIREBALL.create(level);
        if (fireball == null) {
            throw new IllegalStateException("failed to create small fireball");
        }
        fireball.setPos(1400.5, 100.5, 1400.5);
        fireball.setDeltaMovement(0.0, 0.0, 0.6);
        level.addFreshEntity(fireball);
        for (int i = 0; i < 10 && !fireball.isRemoved(); i++) {
            fireball.tick();
        }
        boolean removed = fireball.isRemoved();
        if (!removed) {
            fireball.discard();
        }
        return removed;
    }
}
