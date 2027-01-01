package io.github.lijiahua1024.rotcennoc.verifier.harness;

import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Restores deterministic world state, arena entities/blocks, random seed, and chunk unload state
 * between scenario executions inside a resident Forge daemon.
 */
public final class WorldResetter {
    private static final BlockPos S06_ANVIL_POS = new BlockPos(600, 100, 600);
    private static final BlockPos S10_CROP_POS = new BlockPos(1000, 100, 1000);
    private static final BlockPos S10_UNLOADED_POS = new BlockPos(30000, 100, 30000);

    private static final List<AABB> ARENA_BOXES = List.of(
            new AABB(90, 90, 90, 120, 120, 120),
            new AABB(190, 90, 190, 225, 120, 210),
            new AABB(390, 90, 390, 412, 120, 412),
            new AABB(595, 95, 595, 605, 105, 605),
            new AABB(895, 95, 895, 905, 105, 905),
            new AABB(995, 95, 995, 1005, 106, 1005),
            QuestionArena.ARENA_BOX
    );

    private WorldResetter() {
    }

    public static void stabilizeWorld(MinecraftServer server, ServerLevel level) {
        GameRules rules = server.getGameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
        level.setDayTime(6000L);
    }

    public static void resetBeforeScenario(MinecraftServer server, ServerLevel level, long seed, String scenarioName) {
        TestHooks.reset();
        stabilizeWorld(server, level);
        QuestionScenario qs = QuestionScenarioRegistry.get(scenarioName);
        if (qs != null) {
            QuestionArena.ensureArenaLoaded(level, qs.arenaPositions());
            QuestionArena.clearArena(level);
        } else {
            Scenarios.forceLoadArenaChunks(level);
            clearAllArenaEntities(level);
            if ("s06_anvil_menu".equals(scenarioName)) {
                level.setBlock(S06_ANVIL_POS, Blocks.AIR.defaultBlockState(), 3);
            } else if ("s09_block_entity_save_reload".equals(scenarioName)) {
                level.setBlock(Scenarios.S09_BE_POS, Blocks.AIR.defaultBlockState(), 3);
            } else if ("s10_crop_random_tick".equals(scenarioName)) {
                level.setBlock(S10_CROP_POS, Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(S10_CROP_POS.offset(0, 2, 0), Blocks.AIR.defaultBlockState(), 3);
                ensureS10UnloadedAreaEvicted(server, level);
            }
        }
        resetRandomSequences(level);
        level.random.setSeed(seed);
    }

    public static void resetAfterRun(MinecraftServer server, ServerLevel level, long seed) {
        TestHooks.reset();
        stabilizeWorld(server, level);
        clearAllArenaEntities(level);
        if (level.isPositionEntityTicking(QuestionArena.ORIGIN)) {
            QuestionArena.clearArena(level);
        }
        level.setBlock(S06_ANVIL_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(Scenarios.S09_BE_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(S10_CROP_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(S10_CROP_POS.offset(0, 2, 0), Blocks.AIR.defaultBlockState(), 3);
        ensureS10UnloadedAreaEvicted(server, level);
        Scenarios.forceLoadArenaChunks(level);
        resetRandomSequences(level);
        level.random.setSeed(seed);
    }

    /**
     * Clears Minecraft 1.20.1's {@code ServerLevel.randomSequences} ({@code RandomSequences}) map
     * so deterministic loot-table RNG streams (e.g. {@code minecraft:entities/pig} in s04) start
     * from step 0 identically to a freshly booted Forge server.
     */
    public static void resetRandomSequences(ServerLevel level) {
        try {
            ClassLoader sysCl = ClassLoader.getSystemClassLoader();
            Class<?> agentCls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.verifier.agent.VerifierAgent", false, sysCl);
            Object randSeqs = agentCls.getMethod("readFieldByTypeOrName", Object.class, String.class)
                    .invoke(null, level, "RandomSequences");
            if (randSeqs == null) {
                throw new IllegalStateException("Could not locate RandomSequences field on ServerLevel");
            }
            int cleared = (int) agentCls.getMethod("clearMapFields", Object.class).invoke(null, randSeqs);
            if (cleared <= 0) {
                throw new IllegalStateException("No Map field cleared on RandomSequences: " + randSeqs.getClass());
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to reset ServerLevel RandomSequences", e);
        }
    }

    public static void clearAllArenaEntities(ServerLevel level) {
        for (AABB box : ARENA_BOXES) {
            for (Entity e : level.getEntities((Entity) null, box, ent -> !(ent instanceof Player))) {
                e.discard();
            }
        }
    }

    /**
     * Unloads chunk region around {@link Scenarios#S09_BE_POS} from memory until {@code beforeBe}
     * is genuinely removed by {@code ServerLevel.unload(LevelChunk)}, then re-forces and reloads
     * the chunk from saved disk NBT so {@code BlockEntity.load(CompoundTag)} genuinely executes.
     */
    public static UnloadStats unloadAndReloadS09Chunk(MinecraftServer server, ServerLevel level, BlockEntity beforeBe) {
        int cx = Scenarios.S09_BE_POS.getX() >> 4;
        int cz = Scenarios.S09_BE_POS.getZ() >> 4;
        long t0 = System.nanoTime();

        // TicketType.FORCED (level 31) propagates up to ChunkMap.MAX_CHUNK_DISTANCE (44), i.e. 13 chunks.
        // Unforce every forced chunk within Chebyshev distance 15 of (cx, cz) (including s10 at (62, 62),
        // which is only 5 chunks away!) so (cx, cz) rises above ticket level 44 and truly unloads.
        java.util.List<net.minecraft.world.level.ChunkPos> temporarilyUnforced = new java.util.ArrayList<>();
        for (long posLong : new java.util.ArrayList<>(level.getForcedChunks())) {
            int fx = net.minecraft.world.level.ChunkPos.getX(posLong);
            int fz = net.minecraft.world.level.ChunkPos.getZ(posLong);
            if (Math.max(Math.abs(fx - cx), Math.abs(fz - cz)) <= 15) {
                temporarilyUnforced.add(new net.minecraft.world.level.ChunkPos(fx, fz));
                level.setChunkForced(fx, fz, false);
            }
        }

        int ticks = 0;
        boolean evicted = false;
        boolean chunkNowWasNull = false;
        for (int i = 1; i <= 300; i++) {
            ticks = i;
            level.getChunkSource().tick(() -> true, true);
            drainExecutors(server, level);
            boolean beGone = (beforeBe == null) || beforeBe.isRemoved();
            boolean chunkGone = level.getChunkSource().getChunkNow(cx, cz) == null;
            if (chunkGone) {
                chunkNowWasNull = true;
            }
            if (beGone && chunkGone) {
                // Run two extra drain passes to ensure pendingUnloads callbacks finish cleanly.
                for (int extra = 0; extra < 2; extra++) {
                    level.getChunkSource().tick(() -> true, true);
                    drainExecutors(server, level);
                }
                evicted = true;
                break;
            }
            sleepQuietly(2);
        }

        for (net.minecraft.world.level.ChunkPos cp : temporarilyUnforced) {
            level.setChunkForced(cp.x, cp.z, true);
        }
        Scenarios.forceLoadArenaChunks(level);
        level.getChunk(cx, cz);
        drainExecutors(server, level);

        BlockEntity afterBe = level.getBlockEntity(Scenarios.S09_BE_POS);
        boolean newInstance = afterBe != null && afterBe != beforeBe
                && (beforeBe == null || beforeBe.isRemoved());
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        return new UnloadStats(evicted, chunkNowWasNull, newInstance, ticks, elapsedMs, afterBe);
    }

    public record UnloadStats(
            boolean evicted,
            boolean chunkNowWasNull,
            boolean newInstance,
            int ticks,
            double elapsedMs,
            BlockEntity reloadedBlockEntity
    ) {
    }

    /**
     * Ensures chunks around (30000, 100, 30000) used by s10's unloaded-chunk guard are not loaded
     * (mutations such as P41 intentionally force-load them during a mutated run).
     */
    public static void ensureS10UnloadedAreaEvicted(MinecraftServer server, ServerLevel level) {
        int cx = S10_UNLOADED_POS.getX() >> 4;
        int cz = S10_UNLOADED_POS.getZ() >> 4;
        if (!anyChunkLoaded(level, cx, cz, 1)) {
            return;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setChunkForced(cx + dx, cz + dz, false);
            }
        }
        for (int i = 0; i < 300; i++) {
            level.getChunkSource().tick(() -> true, true);
            drainExecutors(server, level);
            if (!anyChunkLoaded(level, cx, cz, 1) && !level.isAreaLoaded(S10_UNLOADED_POS, 1)) {
                for (int extra = 0; extra < 2; extra++) {
                    level.getChunkSource().tick(() -> true, true);
                    drainExecutors(server, level);
                }
                break;
            }
            sleepQuietly(2);
        }
        if (level.hasChunk(cx, cz) || level.isAreaLoaded(S10_UNLOADED_POS, 1)) {
            throw new IllegalStateException("Failed to evict s10 unloaded-area probe chunks around (" + cx + "," + cz + ")");
        }
    }

    private static boolean anyChunkLoaded(ServerLevel level, int cx, int cz, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (level.getChunkSource().getChunkNow(cx + dx, cz + dz) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void drainExecutors(MinecraftServer server, ServerLevel level) {
        int guard = 0;
        while (guard++ < 2000) {
            boolean did = level.getChunkSource().pollTask();
            did |= server.pollTask();
            if (!did) {
                break;
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
