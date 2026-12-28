package io.github.lijiahua1024.rotcennoc.adaptprobe;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.item.ItemExpireEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.entity.player.BonemealEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure Forge event probe (D15: depends only on Forge API) for Task 10 Criteria 2 & 3.
 * Counts Forge EVENT_BUS events emitted inside the 6 auto-adapted methods (R1-R6) and the
 * 1 fallback method (FarmBlock#fallOn). Inactive unless -Dartynis.adapt.forgeEventsOut is set.
 */
@Mod(ForgeAdaptProbeMod.MOD_ID)
public final class ForgeAdaptProbeMod {
    public static final String MOD_ID = "artynis_forge_adapt_probe";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final String OUT_PATH = System.getProperty("artynis.adapt.forgeEventsOut", "");

    private static final AtomicInteger BONEMEAL_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger LIVING_HEAL_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger ENTITY_JOIN_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger COBBLESTONE_DROP_JOIN_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger BUCKET_EMPTY_SOUND_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger LIVING_KNOCKBACK_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger TOOL_MODIFICATION_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger ITEM_EXPIRE_EVENTS = new AtomicInteger(0);
    private static final AtomicInteger FARMLAND_TRAMPLE_EVENTS = new AtomicInteger(0);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);

    public ForgeAdaptProbeMod() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        MinecraftForge.EVENT_BUS.addListener((BonemealEvent e) -> BONEMEAL_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((LivingHealEvent e) -> LIVING_HEAL_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((EntityJoinLevelEvent e) -> {
            ENTITY_JOIN_EVENTS.incrementAndGet();
            if (e.getEntity() instanceof ItemEntity ie && ie.getItem().is(Items.COBBLESTONE)) {
                COBBLESTONE_DROP_JOIN_EVENTS.incrementAndGet();
            }
        });
        MinecraftForge.EVENT_BUS.addListener((PlayLevelSoundEvent.AtPosition e) -> {
            if (e.getSound() != null && e.getSound().value() == SoundEvents.BUCKET_EMPTY) {
                BUCKET_EMPTY_SOUND_EVENTS.incrementAndGet();
            }
        });
        MinecraftForge.EVENT_BUS.addListener((LivingKnockBackEvent e) -> LIVING_KNOCKBACK_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.BlockToolModificationEvent e) -> TOOL_MODIFICATION_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((ItemExpireEvent e) -> ITEM_EXPIRE_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.FarmlandTrampleEvent e) -> FARMLAND_TRAMPLE_EVENTS.incrementAndGet());
        MinecraftForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> writeReportOnce());
        Runtime.getRuntime().addShutdownHook(new Thread(ForgeAdaptProbeMod::writeReportOnce, "ForgeAdaptProbe-Report"));
        LOGGER.info("[FORGE-ADAPT-PROBE] Registered 7 Forge EVENT_BUS listeners (out={})", OUT_PATH);
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        String json = "{\n"
                + "  \"bonemeal_events\": " + BONEMEAL_EVENTS.get() + ",\n"
                + "  \"living_heal_events\": " + LIVING_HEAL_EVENTS.get() + ",\n"
                + "  \"entity_join_events\": " + ENTITY_JOIN_EVENTS.get() + ",\n"
                + "  \"cobblestone_drop_join_events\": " + COBBLESTONE_DROP_JOIN_EVENTS.get() + ",\n"
                + "  \"bucket_empty_sound_events\": " + BUCKET_EMPTY_SOUND_EVENTS.get() + ",\n"
                + "  \"living_knockback_events\": " + LIVING_KNOCKBACK_EVENTS.get() + ",\n"
                + "  \"tool_modification_events\": " + TOOL_MODIFICATION_EVENTS.get() + ",\n"
                + "  \"item_expire_events\": " + ITEM_EXPIRE_EVENTS.get() + ",\n"
                + "  \"farmland_trample_events\": " + FARMLAND_TRAMPLE_EVENTS.get() + "\n"
                + "}\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
            LOGGER.info("[FORGE-ADAPT-PROBE] Wrote event counts to {}", p);
        } catch (IOException e) {
            LOGGER.error("[FORGE-ADAPT-PROBE] Failed writing report to {}", OUT_PATH, e);
        }
    }
}
