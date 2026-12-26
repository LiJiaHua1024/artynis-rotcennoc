package dev.artynis.pilot.runner;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import dev.artynis.pilot.insert.PilotExplosionAccess;
import dev.artynis.pilot.probe.PilotModeConfig;
import dev.artynis.pilot.probe.PilotProbeState;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.capabilities.CapabilityProvider;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

public class PilotFabricRunner implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("pilot-fabric-runner");

    private static boolean serverTestsRan = false;
    private static int serverTickCounter = 0;

    // Fabric API block-break event probe counters for S2
    private static BlockPos s2FabricWatchPos = null;
    private static boolean s2FabricBeforeCancel = false;
    private static int s2FabricBeforeCount = 0;
    private static int s2FabricAfterCount = 0;
    private static int s2FabricCanceledCount = 0;

    @Override
    public void onInitialize() {
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (s2FabricWatchPos != null && s2FabricWatchPos.equals(pos)) {
                s2FabricBeforeCount++;
                return !s2FabricBeforeCancel;
            }
            return true;
        });
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (s2FabricWatchPos != null && s2FabricWatchPos.equals(pos)) {
                s2FabricAfterCount++;
            }
        });
        PlayerBlockBreakEvents.CANCELED.register((world, player, pos, state, blockEntity) -> {
            if (s2FabricWatchPos != null && s2FabricWatchPos.equals(pos)) {
                s2FabricCanceledCount++;
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!"server".equals(System.getProperty("pilot.run.side"))) return;
            if (serverTestsRan) return;
            if (++serverTickCounter < 5) return;
            serverTestsRan = true;

            JsonObject root = new JsonObject();
            root.addProperty("environment", "fabric-0.20.1-server");
            root.addProperty("mode", PilotModeConfig.mode());
            root.addProperty("replace_hook", PilotModeConfig.replaceHook());
            root.addProperty("samples", System.getProperty("pilot.samples", "S1,S2,S3,S4,S5"));
            try {
                runServerSamplesInto(server, root);
                root.addProperty("error", "");
            } catch (Throwable t) {
                LOGGER.error("Pilot fabric server test failed", t);
                root.addProperty("error", t.toString());
            } finally {
                writeResult(root);
                server.halt(false);
            }
        });
    }

    public static void runServerSamplesInto(MinecraftServer server, JsonObject root) {
        ServerLevel level = server.overworld();
        if (PilotModeConfig.isSampleEnabled("S1") || PilotModeConfig.isBaseline()) {
            root.add("S1", runSampleSafe(() -> runS1(level)));
        }
        if (PilotModeConfig.isSampleEnabled("S2") || PilotModeConfig.isBaseline()) {
            root.add("S2", runSampleSafe(() -> runS2(server, level)));
        }
        if (PilotModeConfig.isSampleEnabled("S3") || PilotModeConfig.isBaseline()) {
            root.add("S3", runSampleSafe(PilotFabricRunner::runS3));
        }
        if (PilotModeConfig.isSampleEnabled("S4") || PilotModeConfig.isBaseline()) {
            root.add("S4", runSampleSafe(() -> runS4(level)));
        }
    }

    @FunctionalInterface
    private interface SampleCall {
        JsonObject run() throws Throwable;
    }

    private static JsonObject runSampleSafe(SampleCall call) {
        try {
            return call.run();
        } catch (Throwable t) {
            LOGGER.error("Sample threw exception", t);
            JsonObject err = new JsonObject();
            err.addProperty("pass", false);
            err.addProperty("exception", t.toString());
            return err;
        }
    }

    public static JsonObject runS1(ServerLevel level) {
        JsonObject out = new JsonObject();
        PilotProbeState.resetS1();

        // S1a: hurt 4.0 -> 7.0, damage 7.0 -> 5.5
        Pig pigA = EntityType.PIG.create(level);
        pigA.setPos(0.5, 100.0, 0.5);
        level.addFreshEntity(pigA);
        float initHpA = pigA.getHealth();
        PilotProbeState.s1TargetUuid = pigA.getUUID();
        PilotProbeState.s1Log.clear();
        PilotProbeState.s1OverrideHurt = 7.0f; PilotProbeState.s1CancelHurt = false;
        PilotProbeState.s1OverrideDamage = 5.5f; PilotProbeState.s1CancelDamage = false;
        pigA.invulnerableTime = 0;
        pigA.hurt(level.damageSources().generic(), 4.0f);
        float afterHpA = pigA.getHealth();
        List<String> logA = new ArrayList<>(PilotProbeState.s1Log);
        pigA.discard();

        // S1b: cancel hurt -> no damage hook, no hp loss
        Pig pigB = EntityType.PIG.create(level);
        pigB.setPos(2.5, 100.0, 0.5);
        level.addFreshEntity(pigB);
        float initHpB = pigB.getHealth();
        PilotProbeState.s1TargetUuid = pigB.getUUID();
        PilotProbeState.s1Log.clear();
        PilotProbeState.s1OverrideHurt = -1f; PilotProbeState.s1CancelHurt = true;
        PilotProbeState.s1OverrideDamage = -1f; PilotProbeState.s1CancelDamage = false;
        pigB.invulnerableTime = 0;
        pigB.hurt(level.damageSources().generic(), 4.0f);
        float afterHpB = pigB.getHealth();
        List<String> logB = new ArrayList<>(PilotProbeState.s1Log);
        pigB.discard();

        // S1c: cancel damage -> both fire in order, no hp loss
        Pig pigC = EntityType.PIG.create(level);
        pigC.setPos(4.5, 100.0, 0.5);
        level.addFreshEntity(pigC);
        float initHpC = pigC.getHealth();
        PilotProbeState.s1TargetUuid = pigC.getUUID();
        PilotProbeState.s1Log.clear();
        PilotProbeState.s1OverrideHurt = -1f; PilotProbeState.s1CancelHurt = false;
        PilotProbeState.s1OverrideDamage = -1f; PilotProbeState.s1CancelDamage = true;
        pigC.invulnerableTime = 0;
        pigC.hurt(level.damageSources().generic(), 4.0f);
        float afterHpC = pigC.getHealth();
        List<String> logC = new ArrayList<>(PilotProbeState.s1Log);
        pigC.discard();
        PilotProbeState.resetS1();

        boolean passA = Math.abs((initHpA - afterHpA) - 5.5f) < 1e-4f
                && logA.equals(List.of("hurt(4.0->7.0)", "damage(7.0->5.5)"));
        boolean passB = Math.abs(initHpB - afterHpB) < 1e-4f
                && logB.equals(List.of("hurt(4.0->cancel)"));
        boolean passC = Math.abs(initHpC - afterHpC) < 1e-4f
                && logC.equals(List.of("hurt(4.0->4.0)", "damage(4.0->cancel)"));

        out.addProperty("pass", passA && passB && passC);
        out.addProperty("s1a_hp_delta", initHpA - afterHpA);
        out.add("s1a_log", toJsonArray(logA));
        out.addProperty("s1b_hp_delta", initHpB - afterHpB);
        out.add("s1b_log", toJsonArray(logB));
        out.addProperty("s1c_hp_delta", initHpC - afterHpC);
        out.add("s1c_log", toJsonArray(logC));
        return out;
    }

    public static JsonObject runS2(MinecraftServer server, ServerLevel level) {
        JsonObject out = new JsonObject();
        PilotProbeState.resetS2();

        BlockPos posA = new BlockPos(10, 100, 10);
        BlockPos posB = new BlockPos(12, 100, 10);
        BlockPos posC = new BlockPos(14, 100, 10);

        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(UUID.randomUUID(), "PilotTester"));
        Connection dummyConn = new Connection(PacketFlow.SERVERBOUND);
        player.connection = new ServerGamePacketListenerImpl(server, dummyConn, player) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, @Nullable PacketSendListener listener) {}
        };
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(10.5, 101.0, 10.5);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));

        // S2a: Forge BreakEvent vetoes
        level.setBlock(posA, Blocks.STONE.defaultBlockState(), 3);
        PilotProbeState.s2WatchPos = posA;
        PilotProbeState.s2CancelBreak = true;
        PilotProbeState.s2ExpOverride = -1;
        PilotProbeState.s2BreakEventCount = 0;
        s2FabricWatchPos = posA; s2FabricBeforeCancel = false;
        s2FabricBeforeCount = 0; s2FabricAfterCount = 0; s2FabricCanceledCount = 0;

        boolean resA = player.gameMode.destroyBlock(posA);
        boolean stillStoneA = level.getBlockState(posA).is(Blocks.STONE);
        int forgeCntA = PilotProbeState.s2BreakEventCount;

        // S2b: Forge allows + exp=13, Fabric allows -> BEFORE=1, AFTER=1, CANCELED=0, exp=13
        level.setBlock(posB, Blocks.STONE.defaultBlockState(), 3);
        AABB expBoxB = new AABB(posB).inflate(3.0);
        level.getEntitiesOfClass(ExperienceOrb.class, expBoxB).forEach(Entity::discard);
        PilotProbeState.s2WatchPos = posB;
        PilotProbeState.s2CancelBreak = false;
        PilotProbeState.s2ExpOverride = 13;
        PilotProbeState.s2BreakEventCount = 0;
        s2FabricWatchPos = posB; s2FabricBeforeCancel = false;
        s2FabricBeforeCount = 0; s2FabricAfterCount = 0; s2FabricCanceledCount = 0;

        boolean resB = player.gameMode.destroyBlock(posB);
        boolean isAirB = level.getBlockState(posB).isAir();
        int totalExpB = level.getEntitiesOfClass(ExperienceOrb.class, expBoxB)
                .stream().mapToInt(ExperienceOrb::getValue).sum();
        int fabBeforeB = s2FabricBeforeCount;
        int fabAfterB = s2FabricAfterCount;
        int fabCanceledB = s2FabricCanceledCount;

        // S2c: Fabric BEFORE cancels, Forge allows with exp=7 -> block remains, CANCELED=1, AFTER=0, exp=0
        level.setBlock(posC, Blocks.STONE.defaultBlockState(), 3);
        AABB expBoxC = new AABB(posC).inflate(3.0);
        level.getEntitiesOfClass(ExperienceOrb.class, expBoxC).forEach(Entity::discard);
        PilotProbeState.s2WatchPos = posC;
        PilotProbeState.s2CancelBreak = false;
        PilotProbeState.s2ExpOverride = 7;
        PilotProbeState.s2BreakEventCount = 0;
        s2FabricWatchPos = posC; s2FabricBeforeCancel = true;
        s2FabricBeforeCount = 0; s2FabricAfterCount = 0; s2FabricCanceledCount = 0;

        boolean resC = player.gameMode.destroyBlock(posC);
        boolean stillStoneC = level.getBlockState(posC).is(Blocks.STONE);
        int totalExpC = level.getEntitiesOfClass(ExperienceOrb.class, expBoxC)
                .stream().mapToInt(ExperienceOrb::getValue).sum();
        int fabBeforeC = s2FabricBeforeCount;
        int fabAfterC = s2FabricAfterCount;
        int fabCanceledC = s2FabricCanceledCount;

        s2FabricWatchPos = null;
        PilotProbeState.resetS2();

        boolean passA = !resA && stillStoneA && forgeCntA == 1;
        boolean passB = resB && isAirB && totalExpB == 13 && fabBeforeB == 1 && fabAfterB == 1 && fabCanceledB == 0;
        boolean passC = !resC && stillStoneC && totalExpC == 0 && fabBeforeC == 1 && fabAfterC == 0 && fabCanceledC == 1;

        out.addProperty("pass", passA && passB && passC);
        out.addProperty("s2a_returned", resA);
        out.addProperty("s2a_block_still_stone", stillStoneA);
        out.addProperty("s2b_returned", resB);
        out.addProperty("s2b_block_is_air", isAirB);
        out.addProperty("s2b_exp_dropped", totalExpB);
        out.addProperty("s2b_fabric_before", fabBeforeB);
        out.addProperty("s2b_fabric_after", fabAfterB);
        out.addProperty("s2c_returned", resC);
        out.addProperty("s2c_block_still_stone", stillStoneC);
        out.addProperty("s2c_exp_dropped", totalExpC);
        out.addProperty("s2c_fabric_before", fabBeforeC);
        out.addProperty("s2c_fabric_after", fabAfterC);
        out.addProperty("s2c_fabric_canceled", fabCanceledC);
        return out;
    }

    public static JsonObject runS3() throws Exception {
        JsonObject out = new JsonObject();
        boolean extendsCapProvider = CapabilityProvider.class.isAssignableFrom(ItemStack.class);
        String superName = ItemStack.class.getSuperclass().getName();

        PilotProbeState.s3CtorSuperCalls = 0;
        PilotProbeState.s3GatherCapCalls = 0;
        PilotProbeState.s3TrackEnabled = true;

        Holder<Item> holder = BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND_SWORD);
        ItemStack c1 = new ItemStack(Items.DIAMOND_SWORD);
        ItemStack c2 = new ItemStack(Items.DIAMOND_SWORD, 1);
        ItemStack c3 = new ItemStack(holder);
        ItemStack c4 = new ItemStack(holder, 1);
        ItemStack c5 = null;
        boolean hasForge3ArgCtor = false;
        try {
            Constructor<ItemStack> ctor3 = ItemStack.class.getConstructor(net.minecraft.world.level.ItemLike.class, int.class, CompoundTag.class);
            c5 = ctor3.newInstance(Items.DIAMOND_SWORD, 1, null);
            hasForge3ArgCtor = true;
        } catch (NoSuchMethodException ignored) {
        }

        c2.setDamageValue(5);
        c2.setHoverName(Component.literal("PilotSword"));

        CompoundTag saved = c2.save(new CompoundTag());
        boolean noForgeCapsKey = !saved.contains("ForgeCaps");
        ItemStack copied = c2.copy();
        CompoundTag copiedSaved = copied.save(new CompoundTag());
        ItemStack loaded = ItemStack.of(saved);
        CompoundTag loadedSaved = loaded.save(new CompoundTag());
        ItemStack cEmpty = ItemStack.EMPTY;

        PilotProbeState.s3TrackEnabled = false;

        List<ItemStack> allStacks = new ArrayList<>(List.of(c1, c2, c3, c4, cEmpty, copied, loaded));
        if (c5 != null) allStacks.add(c5);

        boolean allCapsInitialized = extendsCapProvider;
        if (extendsCapProvider) {
            for (ItemStack st : allStacks) {
                CapabilityProvider<?> cp = (CapabilityProvider<?>) (Object) st;
                if (!cp.pilotIsInitialized() || !cp.pilotIsLazy()) {
                    allCapsInitialized = false;
                }
            }
        }

        // 7 newly constructed non-empty stacks (c1,c2,c3,c4,c5,copied,loaded) should each invoke super + gatherCapabilities
        boolean ctorCountsOk = PilotProbeState.s3CtorSuperCalls >= 6 && PilotProbeState.s3GatherCapCalls >= 6;
        boolean copyMatches = ItemStack.isSameItemSameTags(c2, copied) && saved.equals(copiedSaved);
        boolean roundTripMatches = saved.equals(loadedSaved) && ItemStack.isSameItemSameTags(c2, loaded);
        boolean emptyCopyOk = (cEmpty.copy() == ItemStack.EMPTY) && ItemStack.of(new CompoundTag()).isEmpty();

        boolean pass = extendsCapProvider && hasForge3ArgCtor && allCapsInitialized && ctorCountsOk
                && noForgeCapsKey && copyMatches && roundTripMatches && emptyCopyOk;

        out.addProperty("pass", pass);
        out.addProperty("super_class", superName);
        out.addProperty("extends_capability_provider", extendsCapProvider);
        out.addProperty("has_forge_3arg_ctor", hasForge3ArgCtor);
        out.addProperty("all_ctors_caps_ok", allCapsInitialized);
        out.addProperty("ctor_super_calls", PilotProbeState.s3CtorSuperCalls);
        out.addProperty("gather_cap_calls", PilotProbeState.s3GatherCapCalls);
        out.addProperty("no_forge_caps_nbt_when_empty", noForgeCapsKey);
        out.addProperty("copy_matches_vanilla", copyMatches);
        out.addProperty("save_load_matches_vanilla", roundTripMatches);
        out.addProperty("saved_nbt", saved.toString());
        return out;
    }

    public static JsonObject runS4(ServerLevel level) throws Exception {
        JsonObject out = new JsonObject();
        PilotProbeState.resetS4();

        BlockPos center = new BlockPos(30, 100, 30);
        BlockPos testBlockPos = new BlockPos(31, 100, 30);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(testBlockPos, Blocks.STONE.defaultBlockState(), 3);

        Pig pigKeep = EntityType.PIG.create(level);
        pigKeep.setPos(30.5, 100.0, 31.5);
        level.addFreshEntity(pigKeep);
        float initKeep = pigKeep.getHealth();

        Pig pigRemoved = EntityType.PIG.create(level);
        pigRemoved.setPos(29.5, 100.0, 30.5);
        level.addFreshEntity(pigRemoved);
        float initRemoved = pigRemoved.getHealth();

        double cx = 30.5, cy = 100.5, cz = 30.5;
        Explosion exp = new Explosion(level, null, null, null, cx, cy, cz, 4.0f, false, Explosion.BlockInteraction.DESTROY);

        Vec3 pos = null;
        try {
            Method m = Explosion.class.getMethod("getPosition");
            pos = (Vec3) m.invoke(exp);
        } catch (NoSuchMethodException e) {
            if (exp instanceof PilotExplosionAccess acc) {
                pos = acc.pilotGetPosition();
            }
        }
        boolean posOk = pos != null && Math.abs(pos.x - cx) < 1e-6 && Math.abs(pos.y - cy) < 1e-6 && Math.abs(pos.z - cz) < 1e-6;

        PilotProbeState.s4WatchExplosion = exp;
        PilotProbeState.s4WatchBlockPos = testBlockPos;
        PilotProbeState.s4RemoveEntity = pigRemoved;

        exp.explode();
        exp.finalizeExplosion(false);

        int detonateCount = PilotProbeState.s4DetonateCount;
        int canDropCount = PilotProbeState.s4CanDropCount;
        int onExplodedCount = PilotProbeState.s4OnBlockExplodedCount;
        PilotProbeState.resetS4();

        float afterKeep = pigKeep.getHealth();
        float afterRemoved = pigRemoved.getHealth();
        boolean blockRemoved = level.getBlockState(testBlockPos).isAir();
        pigKeep.discard();
        pigRemoved.discard();

        boolean keepHurt = afterKeep < initKeep;
        boolean removedUnhurt = Math.abs(afterRemoved - initRemoved) < 1e-4f;
        boolean blockCallbackOk = onExplodedCount >= 1 && canDropCount >= 1 && blockRemoved;

        boolean pass = posOk && detonateCount == 1 && keepHurt && removedUnhurt && blockCallbackOk;
        out.addProperty("pass", pass);
        out.addProperty("position", pos != null ? pos.toString() : "null");
        out.addProperty("position_ok", posOk);
        out.addProperty("detonate_count", detonateCount);
        out.addProperty("keep_hp_delta", initKeep - afterKeep);
        out.addProperty("removed_hp_delta", initRemoved - afterRemoved);
        out.addProperty("onBlockExploded_count", onExplodedCount);
        out.addProperty("canDropFromExplosion_count", canDropCount);
        out.addProperty("block_is_air", blockRemoved);
        return out;
    }

    static JsonArray toJsonArray(List<String> items) {
        JsonArray arr = new JsonArray();
        for (String s : items) arr.add(s);
        return arr;
    }

    public static void writeResult(JsonObject obj) {
        String outPath = System.getProperty("pilot.out");
        if (outPath == null || outPath.isEmpty()) return;
        try {
            Path p = Paths.get(outPath);
            Files.createDirectories(p.getParent());
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj), StandardCharsets.UTF_8);
            LOGGER.info("Wrote pilot fabric result to {}", p);
        } catch (Exception e) {
            LOGGER.error("Failed writing pilot fabric result", e);
        }
    }
}
