package dev.artynis.pilot.oracle;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.CapabilityProvider;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

@Mod(PilotOracleMod.MOD_ID)
public class PilotOracleMod {
    public static final String MOD_ID = "pilot_oracle";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final RegistryObject<PilotExplodeBlock> EXPLODE_TEST_BLOCK =
            BLOCKS.register("explode_test", () -> new PilotExplodeBlock(BlockBehaviour.Properties.copy(Blocks.STONE)));

    // Shared mutable test state for active sample execution
    private static boolean serverTestsRan = false;
    private static int serverTickCounter = 0;

    // S1 hook state
    private static UUID s1TargetUuid = null;
    private static final List<String> s1Log = new ArrayList<>();
    private static float s1OverrideHurt = -1f;
    private static boolean s1CancelHurt = false;
    private static float s1OverrideDamage = -1f;
    private static boolean s1CancelDamage = false;

    // S2 hook state
    private static BlockPos s2WatchPos = null;
    private static boolean s2CancelBreak = false;
    private static int s2ExpOverride = -1;
    private static int s2BreakEventCount = 0;

    // S4 hook state
    private static Explosion s4WatchExplosion = null;
    private static Entity s4RemoveEntity = null;
    private static int s4DetonateCount = 0;
    private static int s4BlockExplodedCount = 0;
    private static int s4CanDropCount = 0;
    private static boolean s4ExplodeMatchedInstance = false;

    public static class PilotExplodeBlock extends Block {
        public PilotExplodeBlock(Properties props) {
            super(props);
        }

        @Override
        public boolean canDropFromExplosion(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
            if (explosion == s4WatchExplosion) {
                s4CanDropCount++;
            }
            return true;
        }

        @Override
        public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {
            if (explosion == s4WatchExplosion) {
                s4BlockExplodedCount++;
                s4ExplodeMatchedInstance = true;
            }
            super.onBlockExploded(state, level, pos, explosion);
        }
    }

    public PilotOracleMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);

        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(this::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(this::onLivingDamage);
        MinecraftForge.EVENT_BUS.addListener(this::onBlockBreak);
        MinecraftForge.EVENT_BUS.addListener(this::onExplosionDetonate);

        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> PilotClientOracle::init);
    }

    private void onLivingHurt(LivingHurtEvent event) {
        if (s1TargetUuid == null || !s1TargetUuid.equals(event.getEntity().getUUID())) return;
        float orig = event.getAmount();
        if (s1CancelHurt) {
            s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->cancel)", orig));
            event.setCanceled(true);
        } else if (s1OverrideHurt >= 0f) {
            s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->%.1f)", orig, s1OverrideHurt));
            event.setAmount(s1OverrideHurt);
        } else {
            s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->%.1f)", orig, orig));
        }
    }

    private void onLivingDamage(LivingDamageEvent event) {
        if (s1TargetUuid == null || !s1TargetUuid.equals(event.getEntity().getUUID())) return;
        float orig = event.getAmount();
        if (s1CancelDamage) {
            s1Log.add(String.format(Locale.ROOT, "damage(%.1f->cancel)", orig));
            event.setCanceled(true);
        } else if (s1OverrideDamage >= 0f) {
            s1Log.add(String.format(Locale.ROOT, "damage(%.1f->%.1f)", orig, s1OverrideDamage));
            event.setAmount(s1OverrideDamage);
        } else {
            s1Log.add(String.format(Locale.ROOT, "damage(%.1f->%.1f)", orig, orig));
        }
    }

    private void onBlockBreak(BlockEvent.BreakEvent event) {
        if (s2WatchPos == null || !s2WatchPos.equals(event.getPos())) return;
        s2BreakEventCount++;
        if (s2CancelBreak) {
            event.setCanceled(true);
        } else if (s2ExpOverride >= 0) {
            event.setExpToDrop(s2ExpOverride);
        }
    }

    private void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (s4WatchExplosion == null || event.getExplosion() != s4WatchExplosion) return;
        s4DetonateCount++;
        if (s4RemoveEntity != null) {
            event.getAffectedEntities().remove(s4RemoveEntity);
        }
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!"server".equals(System.getProperty("pilot.oracle.mode"))) return;
        if (serverTestsRan) return;
        if (++serverTickCounter < 5) return;
        serverTestsRan = true;

        MinecraftServer server = event.getServer();
        JsonObject root = new JsonObject();
        root.addProperty("environment", "true-forge-47.4.32-server");
        try {
            ServerLevel level = server.overworld();
            root.add("S1", runS1(level));
            root.add("S2", runS2(server, level));
            root.add("S3", runS3());
            root.add("S4", runS4(level));
            root.addProperty("error", "");
        } catch (Throwable t) {
            LOGGER.error("Oracle server test failed", t);
            root.addProperty("error", t.toString());
        } finally {
            writeResult(root);
            server.halt(false);
        }
    }

    private JsonObject runS1(ServerLevel level) {
        JsonObject out = new JsonObject();

        // S1a: modify hurt 4.0 -> 7.0, modify damage 7.0 -> 5.5
        Pig pigA = EntityType.PIG.create(level);
        pigA.setPos(0.5, 100.0, 0.5);
        level.addFreshEntity(pigA);
        float initHpA = pigA.getHealth();
        s1TargetUuid = pigA.getUUID();
        s1Log.clear();
        s1OverrideHurt = 7.0f; s1CancelHurt = false;
        s1OverrideDamage = 5.5f; s1CancelDamage = false;
        pigA.invulnerableTime = 0;
        pigA.hurt(level.damageSources().generic(), 4.0f);
        float afterHpA = pigA.getHealth();
        List<String> logA = new ArrayList<>(s1Log);
        pigA.discard();

        // S1b: cancel hurt -> no damage event, no hp loss
        Pig pigB = EntityType.PIG.create(level);
        pigB.setPos(2.5, 100.0, 0.5);
        level.addFreshEntity(pigB);
        float initHpB = pigB.getHealth();
        s1TargetUuid = pigB.getUUID();
        s1Log.clear();
        s1OverrideHurt = -1f; s1CancelHurt = true;
        s1OverrideDamage = -1f; s1CancelDamage = false;
        pigB.invulnerableTime = 0;
        pigB.hurt(level.damageSources().generic(), 4.0f);
        float afterHpB = pigB.getHealth();
        List<String> logB = new ArrayList<>(s1Log);
        pigB.discard();

        // S1c: cancel damage -> both fire in order, no hp loss
        Pig pigC = EntityType.PIG.create(level);
        pigC.setPos(4.5, 100.0, 0.5);
        level.addFreshEntity(pigC);
        float initHpC = pigC.getHealth();
        s1TargetUuid = pigC.getUUID();
        s1Log.clear();
        s1OverrideHurt = -1f; s1CancelHurt = false;
        s1OverrideDamage = -1f; s1CancelDamage = true;
        pigC.invulnerableTime = 0;
        pigC.hurt(level.damageSources().generic(), 4.0f);
        float afterHpC = pigC.getHealth();
        List<String> logC = new ArrayList<>(s1Log);
        pigC.discard();
        s1TargetUuid = null;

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

    private JsonObject runS2(MinecraftServer server, ServerLevel level) {
        JsonObject out = new JsonObject();
        BlockPos posA = new BlockPos(10, 100, 10);
        BlockPos posB = new BlockPos(12, 100, 10);

        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(UUID.randomUUID(), "PilotTester"));
        Connection dummyConn = new Connection(PacketFlow.SERVERBOUND);
        player.connection = new ServerGamePacketListenerImpl(server, dummyConn, player) {
            @Override
            public void send(Packet<?> packet) {}
            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(10.5, 101.0, 10.5);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));

        // S2a: Forge BreakEvent cancels
        level.setBlock(posA, Blocks.STONE.defaultBlockState(), 3);
        s2WatchPos = posA;
        s2CancelBreak = true;
        s2ExpOverride = -1;
        s2BreakEventCount = 0;
        boolean resA = player.gameMode.destroyBlock(posA);
        boolean stillStoneA = level.getBlockState(posA).is(Blocks.STONE);
        int cntA = s2BreakEventCount;

        // S2b: Forge BreakEvent allows with exp = 13
        level.setBlock(posB, Blocks.STONE.defaultBlockState(), 3);
        AABB expBox = new AABB(posB).inflate(3.0);
        level.getEntitiesOfClass(ExperienceOrb.class, expBox).forEach(Entity::discard);
        s2WatchPos = posB;
        s2CancelBreak = false;
        s2ExpOverride = 13;
        s2BreakEventCount = 0;
        boolean resB = player.gameMode.destroyBlock(posB);
        boolean isAirB = level.getBlockState(posB).isAir();
        int totalExpB = level.getEntitiesOfClass(ExperienceOrb.class, expBox)
                .stream().mapToInt(ExperienceOrb::getValue).sum();
        int cntB = s2BreakEventCount;
        s2WatchPos = null;

        boolean pass = !resA && stillStoneA && cntA == 1
                && resB && isAirB && totalExpB == 13 && cntB == 1;
        out.addProperty("pass", pass);
        out.addProperty("s2a_returned", resA);
        out.addProperty("s2a_block_still_stone", stillStoneA);
        out.addProperty("s2b_returned", resB);
        out.addProperty("s2b_block_is_air", isAirB);
        out.addProperty("s2b_exp_dropped", totalExpB);
        return out;
    }

    private JsonObject runS3() {
        JsonObject out = new JsonObject();
        boolean extendsCapProvider = CapabilityProvider.class.isAssignableFrom(ItemStack.class);
        String superName = ItemStack.class.getSuperclass().getName();

        // Exercise all public & factory constructors
        Holder<Item> holder = BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND_SWORD);
        ItemStack c1 = new ItemStack(Items.DIAMOND_SWORD);
        ItemStack c2 = new ItemStack(Items.DIAMOND_SWORD, 1);
        ItemStack c3 = new ItemStack(holder);
        ItemStack c4 = new ItemStack(holder, 1);
        ItemStack c5 = new ItemStack(Items.DIAMOND_SWORD, 1, null);
        ItemStack cEmpty = ItemStack.EMPTY;

        // Attach vanilla NBT only (no ForgeCaps)
        c2.setDamageValue(5);
        c2.setHoverName(Component.literal("PilotSword"));

        CompoundTag saved = c2.save(new CompoundTag());
        boolean noForgeCapsKey = !saved.contains("ForgeCaps");
        ItemStack copied = c2.copy();
        CompoundTag copiedSaved = copied.save(new CompoundTag());
        ItemStack loaded = ItemStack.of(saved);
        CompoundTag loadedSaved = loaded.save(new CompoundTag());

        boolean capsAccessible = true;
        for (ItemStack st : List.of(c1, c2, c3, c4, c5, cEmpty, copied, loaded)) {
            if (!st.areCapsCompatible(st)) capsAccessible = false;
        }

        boolean copyMatches = ItemStack.isSameItemSameTags(c2, copied) && saved.equals(copiedSaved);
        boolean roundTripMatches = saved.equals(loadedSaved) && ItemStack.isSameItemSameTags(c2, loaded);
        boolean emptyCopyOk = (cEmpty.copy() == ItemStack.EMPTY) && ItemStack.of(new CompoundTag()).isEmpty();

        boolean pass = extendsCapProvider && capsAccessible && noForgeCapsKey && copyMatches && roundTripMatches && emptyCopyOk;
        out.addProperty("pass", pass);
        out.addProperty("super_class", superName);
        out.addProperty("extends_capability_provider", extendsCapProvider);
        out.addProperty("all_ctors_caps_ok", capsAccessible);
        out.addProperty("no_forge_caps_nbt_when_empty", noForgeCapsKey);
        out.addProperty("copy_matches_vanilla", copyMatches);
        out.addProperty("save_load_matches_vanilla", roundTripMatches);
        out.addProperty("saved_nbt", saved.toString());
        return out;
    }

    private JsonObject runS4(ServerLevel level) {
        JsonObject out = new JsonObject();
        BlockPos center = new BlockPos(30, 100, 30);
        BlockPos testBlockPos = new BlockPos(31, 100, 30);

        // Clear a 7x7x7 cube so explosion rays are unobstructed
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(testBlockPos, EXPLODE_TEST_BLOCK.get().defaultBlockState(), 3);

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
        Vec3 pos = exp.getPosition();
        boolean posOk = pos != null && Math.abs(pos.x - cx) < 1e-6 && Math.abs(pos.y - cy) < 1e-6 && Math.abs(pos.z - cz) < 1e-6;

        s4WatchExplosion = exp;
        s4RemoveEntity = pigRemoved;
        s4DetonateCount = 0;
        s4BlockExplodedCount = 0;
        s4CanDropCount = 0;
        s4ExplodeMatchedInstance = false;

        exp.explode();
        exp.finalizeExplosion(false);
        s4WatchExplosion = null;
        s4RemoveEntity = null;

        float afterKeep = pigKeep.getHealth();
        float afterRemoved = pigRemoved.getHealth();
        boolean blockRemoved = level.getBlockState(testBlockPos).isAir();
        pigKeep.discard();
        pigRemoved.discard();

        boolean keepHurt = afterKeep < initKeep;
        boolean removedUnhurt = Math.abs(afterRemoved - initRemoved) < 1e-4f;
        boolean blockCallbackOk = s4BlockExplodedCount >= 1 && s4CanDropCount >= 1 && s4ExplodeMatchedInstance && blockRemoved;

        boolean pass = posOk && s4DetonateCount == 1 && keepHurt && removedUnhurt && blockCallbackOk;
        out.addProperty("pass", pass);
        out.addProperty("position", pos != null ? pos.toString() : "null");
        out.addProperty("position_ok", posOk);
        out.addProperty("detonate_count", s4DetonateCount);
        out.addProperty("keep_hp_delta", initKeep - afterKeep);
        out.addProperty("removed_hp_delta", initRemoved - afterRemoved);
        out.addProperty("onBlockExploded_count", s4BlockExplodedCount);
        out.addProperty("canDropFromExplosion_count", s4CanDropCount);
        out.addProperty("block_is_air", blockRemoved);
        return out;
    }

    static JsonArray toJsonArray(List<String> items) {
        JsonArray arr = new JsonArray();
        for (String s : items) arr.add(s);
        return arr;
    }

    static void writeResult(JsonObject obj) {
        String outPath = System.getProperty("pilot.oracle.out");
        if (outPath == null || outPath.isEmpty()) return;
        try {
            Path p = Paths.get(outPath);
            Files.createDirectories(p.getParent());
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj), StandardCharsets.UTF_8);
            LOGGER.info("Wrote pilot oracle result to {}", p);
        } catch (Exception e) {
            LOGGER.error("Failed writing oracle result", e);
        }
    }
}
