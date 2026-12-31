package io.github.lijiahua1024.rotcennoc.compatrunner.fabric;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.compatrunner.ScriptRunner;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;

/**
 * Fabric runner entrypoint: drives scripts and observes Fabric API gameplay events for D33
 * machine-recorded comparison on both pure Fabric and Fabric + Artynis.
 */
public final class FabricRunnerMod implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(ScriptRunner::onServerTick);

        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (ScriptRunner.isInActiveArena(pos)) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(pos));
                ScriptRunner.recordEvent("fabric:block_break_before", d);
            }
            return true;
        });
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (ScriptRunner.isInActiveArena(pos)) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(pos));
                ScriptRunner.recordEvent("fabric:block_break_after", d);
            }
        });
        PlayerBlockBreakEvents.CANCELED.register((world, player, pos, state, blockEntity) -> {
            if (ScriptRunner.isInActiveArena(pos)) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(pos));
                ScriptRunner.recordEvent("fabric:block_break_canceled", d);
            }
        });

        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (ScriptRunner.isInActiveArena(hit.getBlockPos())) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(hit.getBlockPos()));
                d.addProperty("hand", hand.name());
                ScriptRunner.recordEvent("fabric:use_block", d);
            }
            return InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (ScriptRunner.isInActiveArena(player)) {
                JsonObject d = new JsonObject();
                d.addProperty("hand", hand.name());
                ScriptRunner.recordEvent("fabric:use_item", d);
            }
            return InteractionResultHolder.pass(ItemStack.EMPTY);
        });
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("target", ScriptRunner.describeEntityType(entity));
                d.addProperty("hand", hand.name());
                ScriptRunner.recordEvent("fabric:use_entity", d);
            }
            return InteractionResult.PASS;
        });
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) -> {
            if (ScriptRunner.isInActiveArena(pos)) {
                JsonObject d = new JsonObject();
                d.add("pos", ScriptRunner.relativePos(pos));
                d.addProperty("hand", hand.name());
                ScriptRunner.recordEvent("fabric:attack_block", d);
            }
            return InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("target", ScriptRunner.describeEntityType(entity));
                d.addProperty("hand", hand.name());
                ScriptRunner.recordEvent("fabric:attack_entity", d);
            }
            return InteractionResult.PASS;
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                d.addProperty("damageType", source.getMsgId());
                d.addProperty("amount", Math.round(amount * 1000.0) / 1000.0);
                ScriptRunner.recordEvent("fabric:living_allow_damage", d);
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                d.addProperty("damageType", source.getMsgId());
                ScriptRunner.recordEvent("fabric:living_allow_death", d);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                d.addProperty("damageType", source.getMsgId());
                ScriptRunner.recordEvent("fabric:living_after_death", d);
            }
        });
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, killer, killed) -> {
            if (ScriptRunner.isInActiveArena(killed)) {
                JsonObject d = new JsonObject();
                d.addProperty("killer", ScriptRunner.describeEntityType(killer));
                d.addProperty("killed", ScriptRunner.describeEntityType(killed));
                ScriptRunner.recordEvent("fabric:entity_killed", d);
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                ScriptRunner.recordEvent("fabric:entity_load", d);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                ScriptRunner.recordEvent("fabric:entity_unload", d);
            }
        });
        EntitySleepEvents.START_SLEEPING.register((entity, pos) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                d.add("pos", ScriptRunner.relativePos(pos));
                ScriptRunner.recordEvent("fabric:start_sleeping", d);
            }
        });
        EntitySleepEvents.STOP_SLEEPING.register((entity, pos) -> {
            if (ScriptRunner.isInActiveArena(entity)) {
                JsonObject d = new JsonObject();
                d.addProperty("entity", ScriptRunner.describeEntityType(entity));
                d.add("pos", ScriptRunner.relativePos(pos));
                ScriptRunner.recordEvent("fabric:stop_sleeping", d);
            }
        });
    }
}
