package io.github.lijiahua1024.rotcennoc.testmods.d27;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test mod (D15: depends only on Fabric API) reproducing D27:
 * registers a custom Mob with Mob.createMobAttributes() during onInitialize()
 * and spawns + ticks an instance once the server starts.
 */
public final class FabricD27ReproMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_d27_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d27-repro");
    private static final String OUT_PATH = System.getProperty("artynis.d27.out", "");
    private static final int TARGET_TICKS = Integer.getInteger("artynis.d27.ticks", 5);

    private static final String[] FORGE_ATTRIBUTE_IDS = {
            "forge:swim_speed",
            "forge:nametag_distance",
            "forge:entity_gravity",
            "forge:block_reach",
            "forge:entity_reach",
            "forge:step_height_addition"
    };

    public static EntityType<D27ReproMob> REPRO_MOB;

    private static final Map<String, Attribute> initAttributes = new LinkedHashMap<>();
    private static volatile boolean onInitCompleted = false;
    private static volatile boolean fluidRegistryTouchedInInit = false;
    private static volatile String initWaterPathType = "";
    private static volatile String initLavaPathType = "";
    private static volatile D27ReproMob spawnedMob;
    private static volatile boolean spawnAdded = false;
    private static volatile int ticksObserved = 0;
    private static volatile boolean passed = false;
    private static volatile String failureReason = "";
    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    public static final class D27ReproMob extends PathfinderMob {
        public D27ReproMob(EntityType<? extends PathfinderMob> type, Level level) {
            super(type, level);
        }
    }

    @Override
    public void onInitialize() {
        LOGGER.info("[D27-REPRO] Registering custom mob and default attributes in onInitialize()");

        for (String id : FORGE_ATTRIBUTE_IDS) {
            Attribute attr = BuiltInRegistries.ATTRIBUTE.get(new ResourceLocation(id));
            initAttributes.put(id, attr);
        }

        REPRO_MOB = Registry.register(
                BuiltInRegistries.ENTITY_TYPE,
                new ResourceLocation(MOD_ID, "repro_mob"),
                EntityType.Builder.of(D27ReproMob::new, MobCategory.CREATURE)
                        .sized(0.6F, 1.8F)
                        .build("repro_mob")
        );

        // On Forge-patched LivingEntity.createLivingAttributes(), Mob.createMobAttributes() reads
        // ForgeMod.SWIM_SPEED / NAMETAG_DISTANCE / ENTITY_GRAVITY / STEP_HEIGHT_ADDITION.
        FabricDefaultAttributeRegistry.register(REPRO_MOB, Mob.createMobAttributes());

        // Also query fluid path types during onInitialize via vanilla WalkNodeEvaluator
        // (exercises Forge's IForgeFluid#getBlockPathType -> Fluid#getFluidType() with FluidMixin deleted)
        fluidRegistryTouchedInInit = (Fluids.WATER != null && Fluids.LAVA != null && Fluids.EMPTY != null);
        BlockPathTypes waterPath = WalkNodeEvaluator.getBlockPathTypeStatic(
                singleBlockGetter(Blocks.WATER.defaultBlockState(), Fluids.WATER.defaultFluidState()),
                BlockPos.ZERO.mutable()
        );
        BlockPathTypes lavaPath = WalkNodeEvaluator.getBlockPathTypeStatic(
                singleBlockGetter(Blocks.LAVA.defaultBlockState(), Fluids.LAVA.defaultFluidState()),
                BlockPos.ZERO.mutable()
        );
        initWaterPathType = String.valueOf(waterPath);
        initLavaPathType = String.valueOf(lavaPath);
        LOGGER.info("[D27-REPRO] Early fluid path types in onInitialize(): water={}, lava={}",
                initWaterPathType, initLavaPathType);

        onInitCompleted = true;
        LOGGER.info("[D27-REPRO] Registered mob {} and attributes successfully in onInitialize()", REPRO_MOB);

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricD27ReproMod::writeReportOnce, "D27-Repro-Report"));
    }

    private void onServerStarted(MinecraftServer server) {
        try {
            ServerLevel overworld = server.overworld();
            D27ReproMob mob = REPRO_MOB.create(overworld);
            if (mob == null) {
                fail("REPRO_MOB.create(overworld) returned null");
                writeReportOnce();
                server.halt(false);
                return;
            }
            mob.moveTo(0.5D, 80.0D, 0.5D, 0.0F, 0.0F);
            spawnAdded = overworld.addFreshEntity(mob);
            spawnedMob = mob;
            // Verify BlockState#getAppearance & Block#getAppearance work without IncompatibleClassChangeError
            // when both Forge IForgeBlockState/IForgeBlock and Fabric API FabricBlockState/FabricBlock are present.
            BlockState stone = Blocks.STONE.defaultBlockState();
            BlockState appeared = stone.getAppearance(overworld, BlockPos.ZERO, Direction.UP, stone, BlockPos.ZERO);
            if (appeared != stone) {
                fail("BlockState.getAppearance returned unexpected state: " + appeared);
            }
            LOGGER.info("[D27-REPRO] Spawned repro mob uuid={} added={} alive={}",
                    mob.getUUID(), spawnAdded, mob.isAlive());
            if (!spawnAdded) {
                fail("overworld.addFreshEntity returned false");
            }
        } catch (Throwable t) {
            fail("Spawn failed: " + t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[D27-REPRO] Failed to spawn repro mob", t);
            writeReportOnce();
            server.halt(false);
        }
    }

    private void onEndServerTick(MinecraftServer server) {
        if (REPORT_WRITTEN.get()) {
            return;
        }
        ticksObserved++;
        if (ticksObserved < TARGET_TICKS) {
            return;
        }
        try {
            D27ReproMob mob = spawnedMob;
            if (mob == null) {
                fail("spawnedMob is null after " + ticksObserved + " ticks");
            } else {
                AttributeInstance maxHealth = mob.getAttribute(Attributes.MAX_HEALTH);
                if (maxHealth == null) {
                    fail("Missing vanilla MAX_HEALTH attribute on spawned mob");
                }
                // Check every Forge attribute present in registry matches identity & exists on spawned mob
                for (String id : FORGE_ATTRIBUTE_IDS) {
                    Attribute runtimeAttr = BuiltInRegistries.ATTRIBUTE.get(new ResourceLocation(id));
                    Attribute initAttr = initAttributes.get(id);
                    if (runtimeAttr != null) {
                        if (initAttr == null) {
                            fail("Attribute " + id + " was absent in onInitialize but present at runtime");
                        } else if (initAttr != runtimeAttr) {
                            fail("Attribute " + id + " identity changed between onInitialize and runtime (duplicate registration)");
                        }
                        if (id.equals("forge:swim_speed")
                                || id.equals("forge:nametag_distance")
                                || id.equals("forge:entity_gravity")
                                || id.equals("forge:step_height_addition")) {
                            if (mob.getAttribute(runtimeAttr) == null) {
                                fail("Spawned mob missing Forge living attribute: " + id);
                            }
                        }
                    }
                }
                if (failureReason.isEmpty() && spawnAdded && mob.isAlive() && mob.tickCount > 0) {
                    passed = true;
                } else if (failureReason.isEmpty()) {
                    fail("Mob state invalid: spawnAdded=" + spawnAdded + ", alive=" + mob.isAlive() + ", tickCount=" + mob.tickCount);
                }
            }
        } catch (Throwable t) {
            fail("Tick verification failed: " + t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[D27-REPRO] Tick verification failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void fail(String reason) {
        if (failureReason.isEmpty()) {
            failureReason = reason;
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !REPORT_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            D27ReproMob mob = spawnedMob;
            int initForgeAttrCount = 0;
            int runtimeForgeAttrCount = 0;
            boolean identityPreserved = true;
            for (String id : FORGE_ATTRIBUTE_IDS) {
                Attribute initA = initAttributes.get(id);
                Attribute rtA = BuiltInRegistries.ATTRIBUTE.get(new ResourceLocation(id));
                if (initA != null) initForgeAttrCount++;
                if (rtA != null) runtimeForgeAttrCount++;
                if (rtA != null && initA != rtA) identityPreserved = false;
            }
            String json = "{\n"
                    + "  \"passed\": " + passed + ",\n"
                    + "  \"on_init_completed\": " + onInitCompleted + ",\n"
                    + "  \"fluid_registry_touched_in_init\": " + fluidRegistryTouchedInInit + ",\n"
                    + "  \"init_water_path_type\": " + jsonStr(initWaterPathType) + ",\n"
                    + "  \"init_lava_path_type\": " + jsonStr(initLavaPathType) + ",\n"
                    + "  \"spawn_added\": " + spawnAdded + ",\n"
                    + "  \"mob_alive\": " + (mob != null && mob.isAlive()) + ",\n"
                    + "  \"mob_tick_count\": " + (mob != null ? mob.tickCount : -1) + ",\n"
                    + "  \"ticks_observed\": " + ticksObserved + ",\n"
                    + "  \"init_forge_attr_count\": " + initForgeAttrCount + ",\n"
                    + "  \"runtime_forge_attr_count\": " + runtimeForgeAttrCount + ",\n"
                    + "  \"attribute_identity_preserved\": " + identityPreserved + ",\n"
                    + "  \"failure_reason\": " + jsonStr(failureReason) + "\n"
                    + "}\n";
            Files.writeString(p, json, StandardCharsets.UTF_8);
            LOGGER.info("[D27-REPRO] Wrote report passed={} to {}", passed, p);
        } catch (IOException e) {
            LOGGER.error("[D27-REPRO] Failed to write report to {}", OUT_PATH, e);
        }
    }

    private static BlockGetter singleBlockGetter(BlockState state, FluidState fluidState) {
        return new BlockGetter() {
            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                return pos.equals(BlockPos.ZERO) ? state : Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return pos.equals(BlockPos.ZERO) ? fluidState : Fluids.EMPTY.defaultFluidState();
            }

            @Override
            public int getHeight() {
                return 256;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
