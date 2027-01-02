package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraftforge.common.world.ForgeChunkManager;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.event.level.SleepFinishedTimeEvent;

import java.util.UUID;

/**
 * Q0574: {@code net/minecraft/server/level/ServerLevel#m_8793_} (tick).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#3.1: {@code ForgeEventFactory.onSleepFinished(this, j - j % 24000L, this.getDayTime())}</li>
 *   <li>#4.1: {@code ForgeChunkManager.hasForcedChunks(this)}</li>
 *   <li>#5.1: {@code if (!entity.isRemoved() && !(entity instanceof PartEntity)) guardEntityTick(...)}</li>
 * </ul>
 */
public final class Q0574Scenario implements QuestionScenario {
    private static final BlockPos BED_POS = QuestionArena.ORIGIN;
    private static final UUID FORCE_OWNER = UUID.fromString("00000000-0000-4000-8000-000000000574");
    private static final long SLEEP_BONUS_TICKS = 1234L;

    @Override
    public String questionId() {
        return "Q0574";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origDaylight = rules.getBoolean(GameRules.RULE_DAYLIGHT);
        boolean origMobSpawning = rules.getBoolean(GameRules.RULE_DOMOBSPAWNING);
        boolean origWeather = rules.getBoolean(GameRules.RULE_WEATHER_CYCLE);
        int origRandomTick = rules.getInt(GameRules.RULE_RANDOMTICKING);
        int origSleepPct = rules.getInt(GameRules.RULE_PLAYERS_SLEEPING_PERCENTAGE);
        long origDayTime = level.getDayTime();

        LongList origForced = new LongArrayList(level.getForcedChunks());
        ChunkPos originChunk = new ChunkPos(QuestionArena.ORIGIN);

        ServerPlayer sleeper = null;
        boolean sleeperAdded = false;
        boolean ticketAdded = false;
        boolean forgeForced = false;
        Pig forcedCheckPig = null;
        Pig parentPig = null;
        PartEntity<Entity> partEntity = null;
        Pig pairA = null;
        Pig pairB = null;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);

            // Case 1 (#3.1): Sleep skip fires SleepFinishedTimeEvent and uses its adjusted wake time.
            rules.getRule(GameRules.RULE_DAYLIGHT).set(true, server);
            rules.getRule(GameRules.RULE_PLAYERS_SLEEPING_PERCENTAGE).set(1, server);
            level.setDayTime(18000L);
            level.setBlock(BED_POS, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.HEAD), 3);

            sleeper = QuestionArena.createFakePlayer(server, level, "Q0574Sleeper", BED_POS, GameType.SURVIVAL, ctx);
            level.addNewPlayer(sleeper);
            sleeperAdded = true;
            sleeper.startSleeping(BED_POS);
            level.updateSleepingPlayerList();
            for (int i = 0; i < 105; i++) {
                sleeper.doTick();
            }
            level.updateSleepingPlayerList();

            events.on((SleepFinishedTimeEvent event) -> {
                if (event.getLevel() != level) {
                    return;
                }
                long baseNew = event.getNewTime();
                boolean accepted = event.setTimeAddition(baseNew + SLEEP_BONUS_TICKS);
                JsonObject ev = new JsonObject();
                ev.addProperty("baseNewTime", baseNew);
                ev.addProperty("accepted", accepted);
                ev.addProperty("adjustedNewTime", event.getNewTime());
                ctx.recordEvent("SleepFinishedTimeEvent", ev);
            });

            long dayTimeBeforeSleepTick = level.getDayTime();
            level.tick(() -> true);
            long dayTimeAfterSleepTick = level.getDayTime();
            JsonObject sleepOut = new JsonObject();
            sleepOut.addProperty("dayTimeBefore", dayTimeBeforeSleepTick);
            sleepOut.addProperty("dayTimeAfter", dayTimeAfterSleepTick);
            sleepOut.addProperty("stillSleeping", sleeper.isSleeping());
            ctx.recordReturn("ServerLevel.tick.sleep", sleepOut);

            level.removePlayerImmediately(sleeper, Entity.RemovalReason.DISCARDED);
            sleeperAdded = false;
            level.setBlock(BED_POS, Blocks.AIR.defaultBlockState(), 3);

            // Case 2 (#4.1): With no players and no vanilla forced chunks, Forge forced chunks keep entities ticking.
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.getChunkSource().addRegionTicket(TicketType.START, originChunk, 3, Unit.INSTANCE);
            for (int i = 0; i < origForced.size(); i++) {
                long packed = origForced.getLong(i);
                level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), false);
            }
            level.getChunkSource().tick(() -> true, true);
            ticketAdded = true;

            // Advance emptyTime past vanilla's 300-tick idle cutoff.
            for (int i = 0; i < 310; i++) {
                level.tick(() -> true);
            }

            forcedCheckPig = new Pig(EntityType.PIG, level);
            forcedCheckPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            forcedCheckPig.setNoAi(true);
            forcedCheckPig.setNoGravity(true);
            level.addFreshEntity(forcedCheckPig);

            int ticksBeforeUnforced = forcedCheckPig.tickCount;
            level.tick(() -> true);
            int deltaUnforced = forcedCheckPig.tickCount - ticksBeforeUnforced;

            boolean addedForgeForce = ForgeChunkManager.forceChunk(
                    level, TestMod.MOD_ID, FORCE_OWNER, originChunk.x, originChunk.z, true, true);
            forgeForced = true;
            level.getChunkSource().tick(() -> true, true);
            boolean hasForgeForced = ForgeChunkManager.hasForcedChunks(level);
            boolean entityTicking = level.isPositionEntityTicking(QuestionArena.ORIGIN);
            int ticksBeforeForced = forcedCheckPig.tickCount;
            level.tick(() -> true);
            int deltaForced = forcedCheckPig.tickCount - ticksBeforeForced;

            JsonObject forcedOut = new JsonObject();
            forcedOut.addProperty("vanillaForcedEmpty", level.getForcedChunks().isEmpty());
            forcedOut.addProperty("playersEmpty", level.players().isEmpty());
            forcedOut.addProperty("addedForgeForce", addedForgeForce);
            forcedOut.addProperty("hasForgeForced", hasForgeForced);
            forcedOut.addProperty("entityTicking", entityTicking);
            forcedOut.addProperty("pigTickDeltaUnforced", deltaUnforced);
            forcedOut.addProperty("pigTickDeltaForced", deltaForced);
            ctx.recordReturn("ServerLevel.tick.forcedChunks", forcedOut);

            forcedCheckPig.discard();
            forcedCheckPig = null;

            // Case 3 (#5.1): Removed entities and PartEntity instances are skipped in guardEntityTick.
            final boolean[] guardActive = new boolean[]{true};
            final int[] pairTicks = new int[]{0};
            final boolean[] partTicked = new boolean[]{false};
            final Pig[] pairHolder = new Pig[2];

            pairA = new Pig(EntityType.PIG, level) {
                @Override
                public void tick() {
                    if (!guardActive[0]) {
                        return;
                    }
                    pairTicks[0]++;
                    if (pairHolder[1] != null) {
                        pairHolder[1].discard();
                    }
                }
            };
            pairB = new Pig(EntityType.PIG, level) {
                @Override
                public void tick() {
                    if (!guardActive[0]) {
                        return;
                    }
                    pairTicks[0]++;
                    if (pairHolder[0] != null) {
                        pairHolder[0].discard();
                    }
                }
            };
            pairHolder[0] = pairA;
            pairHolder[1] = pairB;
            pairA.setPos(QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            pairB.setPos(QuestionArena.ORIGIN.getX() - 1.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            pairA.setNoAi(true);
            pairB.setNoAi(true);
            pairA.setNoGravity(true);
            pairB.setNoGravity(true);

            parentPig = new Pig(EntityType.PIG, level);
            parentPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 1.5);
            parentPig.setNoAi(true);
            parentPig.setNoGravity(true);
            partEntity = new PartEntity<Entity>(parentPig) {
                @Override
                protected void defineSynchedData() {
                }

                @Override
                protected void readAdditionalSaveData(CompoundTag tag) {
                }

                @Override
                protected void addAdditionalSaveData(CompoundTag tag) {
                }

                @Override
                public void tick() {
                    if (guardActive[0]) {
                        partTicked[0] = true;
                    }
                }
            };
            partEntity.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 1.5);

            level.addFreshEntity(pairA);
            level.addFreshEntity(pairB);
            level.addFreshEntity(parentPig);
            level.addFreshEntity(partEntity);

            level.tick(() -> true);
            guardActive[0] = false;

            JsonObject guardOut = new JsonObject();
            guardOut.addProperty("pairTickCount", pairTicks[0]);
            guardOut.addProperty("partTicked", partTicked[0]);
            ctx.recordReturn("ServerLevel.tick.entityGuard", guardOut);
        } finally {
            if (pairA != null && !pairA.isRemoved()) {
                pairA.discard();
            }
            if (pairB != null && !pairB.isRemoved()) {
                pairB.discard();
            }
            if (partEntity != null && !partEntity.isRemoved()) {
                partEntity.discard();
            }
            if (parentPig != null && !parentPig.isRemoved()) {
                parentPig.discard();
            }
            if (forcedCheckPig != null && !forcedCheckPig.isRemoved()) {
                forcedCheckPig.discard();
            }
            if (sleeperAdded && sleeper != null) {
                sleeper.stopSleeping();
                level.removePlayerImmediately(sleeper, Entity.RemovalReason.DISCARDED);
            }
            if (forgeForced) {
                ForgeChunkManager.forceChunk(
                        level, TestMod.MOD_ID, FORCE_OWNER, originChunk.x, originChunk.z, false, true);
            }
            for (int i = 0; i < origForced.size(); i++) {
                long packed = origForced.getLong(i);
                level.setChunkForced(ChunkPos.getX(packed), ChunkPos.getZ(packed), true);
            }
            if (ticketAdded) {
                level.getChunkSource().removeRegionTicket(TicketType.START, originChunk, 3, Unit.INSTANCE);
            }
            level.setBlock(BED_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setDayTime(origDayTime);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(origDaylight, server);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(origMobSpawning, server);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(origWeather, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(origRandomTick, server);
            rules.getRule(GameRules.RULE_PLAYERS_SLEEPING_PERCENTAGE).set(origSleepPct, server);
        }
    }
}
