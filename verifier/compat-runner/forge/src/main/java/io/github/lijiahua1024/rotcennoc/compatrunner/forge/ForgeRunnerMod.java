package io.github.lijiahua1024.rotcennoc.compatrunner.forge;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.compatrunner.ScriptRunner;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.ShieldBlockEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;

/**
 * Forge runner entrypoint: drives scripts and observes Forge EventBus gameplay events for D33
 * machine-recorded comparison on both real Forge and Fabric + Artynis.
 */
@Mod("artynis_compat_runner")
public final class ForgeRunnerMod {
    public ForgeRunnerMod() {
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(this::onTick);

        bus.addListener(EventPriority.LOWEST, true, (LivingAttackEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("damageType", e.getSource().getMsgId());
                d.addProperty("amount", round(e.getAmount()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:living_attack", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (LivingHurtEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("damageType", e.getSource().getMsgId());
                d.addProperty("amount", round(e.getAmount()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:living_hurt", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (LivingDamageEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("damageType", e.getSource().getMsgId());
                d.addProperty("amount", round(e.getAmount()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:living_damage", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (LivingDeathEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("damageType", e.getSource().getMsgId());
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:living_death", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (LivingFallEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("distance", round(e.getDistance()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:living_fall", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (ShieldBlockEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("blocked", round(e.getBlockedDamage()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:shield_block", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (BlockEvent.BreakEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getPos())) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(e.getPos()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:block_break", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (BlockEvent.EntityPlaceEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getPos())) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(e.getPos()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:block_place", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (PlayerInteractEvent.RightClickBlock e) -> {
            if (ScriptRunner.isInActiveArena(e.getPos())) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(e.getPos()));
                d.addProperty("hand", e.getHand().name());
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:right_click_block", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (PlayerInteractEvent.RightClickItem e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("hand", e.getHand().name());
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:right_click_item", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (PlayerInteractEvent.EntityInteract e) -> {
            if (ScriptRunner.isInActiveArena(e.getTarget())) {
                JsonObject d = new JsonObject();
                d.addProperty("target", ScriptRunner.describeEntityType(e.getTarget()));
                d.addProperty("hand", e.getHand().name());
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:entity_interact", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (AttackEntityEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getTarget())) {
                JsonObject d = new JsonObject();
                d.addProperty("target", ScriptRunner.describeEntityType(e.getTarget()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:attack_entity", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (EntityJoinLevelEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:entity_join", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (EntityLeaveLevelEvent e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                ScriptRunner.recordEvent("forge:entity_leave", d);
            }
        });
        bus.addListener(EventPriority.LOWEST, true, (LivingEntityUseItemEvent.Start e) -> {
            if (ScriptRunner.isInActiveArena(e.getEntity())) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(e.getEntity()));
                d.addProperty("duration", e.getDuration());
                d.addProperty("canceled", e.isCanceled());
                ScriptRunner.recordEvent("forge:use_item_start", d);
            }
        });
    }

    private void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ScriptRunner.onServerTick(event.getServer());
        }
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
