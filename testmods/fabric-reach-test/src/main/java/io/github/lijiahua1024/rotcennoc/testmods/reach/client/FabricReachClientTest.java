package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Client-side reach probe using vanilla anchors in getPickRange and GameRenderer.pick. */
public final class FabricReachClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_reach_client");
    private static final int BASE_Y = -59;
    private static final int BASE_Z = 20;
    private static final BlockPos BLOCK_POS = new BlockPos(20, BASE_Y, 28);
    private static final double STAND_X = 22.5;
    private static final double STAND_Z = 28.5;

    private int titleTicks;
    private int state;
    private int waitTicks;
    private boolean launchRequested;
    private boolean finished;
    private UUID standId;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.reach.out");
        if (outProp == null || outProp.isBlank() || !parseGroups().contains("rclient")) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
    }

    private void tickSafely(Minecraft mc, String outProp) {
        try {
            tick(mc);
        } catch (Throwable t) {
            LOGGER.error("[REACH-FABRIC-CLIENT] failed", t);
            writeReport(outProp, errorReport(t));
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            if (!launchRequested && mc.screen instanceof TitleScreen) {
                titleTicks++;
                if (titleTicks >= 5) {
                    launchRequested = true;
                    launchFlatWorld(mc, "reach-client-fabric", 1316L);
                }
            }
            return;
        }

        if (state == 0) {
            preparePlayerLane(mc, 20);
            mc.level.setBlock(BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
            MinecraftServer server = mc.getSingleplayerServer();
            if (server == null) {
                return;
            }
            server.execute(() -> {
                ServerLevel level = server.overworld();
                level.setBlock(BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
                ArmorStand stand = EntityType.ARMOR_STAND.create(level);
                if (stand == null) {
                    throw new IllegalStateException("failed to create armor stand");
                }
                stand.moveTo(STAND_X, -60.0, STAND_Z, 0.0f, 0.0f);
                stand.setNoGravity(true);
                stand.setNoAi(true);
                stand.setInvulnerable(true);
                level.addFreshEntity(stand);
                standId = stand.getUUID();
            });
            state = 1;
            return;
        }
        if (state == 1) {
            waitTicks++;
            if (findArmorStand(mc) != null) {
                state = 2;
                return;
            }
            if (waitTicks > 160) {
                throw new IllegalStateException("armor stand did not synchronize");
            }
            return;
        }

        JsonObject group = new JsonObject();
        float pickRange = mc.gameMode.getPickRange();
        group.addProperty("pick_range", pickRange);
        JsonObject block = measurePick(mc, 20);
        JsonObject entity = measurePick(mc, 22);
        group.add("block", block);
        group.add("entity", entity);
        boolean ok = Math.abs(pickRange - 10.0f) < 0.001f
                && "BLOCK".equals(block.get("hitType").getAsString())
                && "20, -59, 28".equals(block.get("blockPos").getAsString())
                && "ENTITY".equals(entity.get("hitType").getAsString())
                && "entity.minecraft.armor_stand".equals(entity.get("crosshairPickEntity").getAsString());
        group.addProperty("ok", ok);
        JsonObject root = new JsonObject();
        root.add("rclient", group);
        writeReport(System.getProperty("artynis.reach.out"), root);
        finished = true;
        mc.stop();
    }

    private static Entity findArmorStand(Minecraft mc) {
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof ArmorStand
                    && Math.abs(entity.getX() - STAND_X) < 0.01
                    && Math.abs(entity.getZ() - STAND_Z) < 0.01) {
                return entity;
            }
        }
        return null;
    }

    private static JsonObject measurePick(Minecraft mc, int laneX) {
        preparePlayerLane(mc, laneX);
        mc.hitResult = null;
        mc.crosshairPickEntity = null;
        mc.gameRenderer.pick(1.0F);

        JsonObject out = new JsonObject();
        HitResult hit = mc.hitResult;
        out.addProperty("hitType", hit == null ? "null" : hit.getType().name());
        if (hit != null) {
            out.addProperty("hitLocation", formatVec(hit.getLocation()));
        }
        if (hit instanceof BlockHitResult blockHit) {
            out.addProperty("blockPos", blockHit.getBlockPos().toShortString());
            out.addProperty("blockDirection", blockHit.getDirection().name());
        }
        if (hit instanceof EntityHitResult entityHit) {
            out.addProperty("entityType", entityHit.getEntity().getType().toString());
        }
        out.addProperty("crosshairPickEntity",
                mc.crosshairPickEntity == null ? "null" : mc.crosshairPickEntity.getType().toString());
        return out;
    }

    private static void preparePlayerLane(Minecraft mc, int laneX) {
        mc.player.setPos(laneX + 0.5, -60.0, BASE_Z + 0.5);
        mc.player.setDeltaMovement(Vec3.ZERO);
        mc.player.setYRot(0.0f);
        mc.player.setXRot(0.0f);
        mc.player.yRotO = 0.0f;
        mc.player.xRotO = 0.0f;
    }

    private static String formatVec(Vec3 v) {
        return String.format(java.util.Locale.ROOT, "%.3f,%.3f,%.3f", v.x, v.y, v.z);
    }

    private static JsonObject errorReport(Throwable t) {
        JsonObject root = new JsonObject();
        root.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        return root;
    }

    private static void writeReport(String outProp, JsonObject root) {
        try {
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[REACH-FABRIC-CLIENT] wrote report -> {}", outPath);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write reach client report", t);
        }
    }

    private static void launchFlatWorld(Minecraft mc, String worldName, long seed) {
        LevelSettings settings = new LevelSettings(
                worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                true, new GameRules(), WorldDataConfiguration.DEFAULT);
        WorldOptions options = new WorldOptions(seed, false, false);
        mc.createWorldOpenFlows().createFreshLevel(
                worldName, settings, options,
                regAccess -> regAccess.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT)
                        .value()
                        .createWorldDimensions());
    }

    private static Set<String> parseGroups() {
        String csv = System.getProperty("artynis.reach.groups", "all");
        Set<String> groups = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        return groups.contains("all") ? Set.of("all", "rserver", "rclient") : groups;
    }
}
