package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Q0883: {@code net/minecraft/world/entity/monster/Zombie#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Zombie.java.patch#1.1}:
 * {@code if (this.conversionTime < 0 && ForgeEventFactory.canLivingConvert(this, EntityType.DROWNED, (timer) -> this.conversionTime = timer))}.
 */
public final class Q0883Scenario implements QuestionScenario {
    private static final UUID ZOMBIE_ALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-000000000883");
    private static final UUID ZOMBIE_CANCEL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000884");

    @Override
    public String questionId() {
        return "Q0883";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie allowZombie = createZombie(level, ZOMBIE_ALLOW_UUID);
        Zombie cancelZombie = createZombie(level, ZOMBIE_CANCEL_UUID);
        List<Entity> spawned = new ArrayList<>();

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if ((event.getEntity() != allowZombie && event.getEntity() != cancelZombie) || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                    event.setConversionTimer(5);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome()).toString());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", ev);
            });
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != allowZombie && event.getEntity() != cancelZombie) {
                    return;
                }
                spawned.add(event.getOutcome());
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            // Case 1: DrownedConversionTime = 1 -> decrements to 0 (not < 0), no conversion event.
            setDrownedTimer(allowZombie, 1);
            currentCase[0] = "timer_still_counting";
            cancelNext[0] = false;
            allowZombie.tick();
            recordZombieState(ctx, currentCase[0], allowZombie);

            // Case 2: DrownedConversionTime = 0 -> decrements to -1, Pre allowed -> converts to Drowned.
            currentCase[0] = "convert_allowed";
            cancelNext[0] = false;
            allowZombie.tick();
            recordZombieState(ctx, currentCase[0], allowZombie);

            // Case 3: DrownedConversionTime = 0, Pre canceled + setConversionTimer(5) -> lambda runs.
            setDrownedTimer(cancelZombie, 0);
            currentCase[0] = "convert_canceled_resets_timer";
            cancelNext[0] = true;
            cancelZombie.tick();
            recordZombieState(ctx, currentCase[0], cancelZombie);
        } finally {
            allowZombie.discard();
            cancelZombie.discard();
            for (Entity entity : spawned) {
                entity.discard();
            }
        }
    }

    private static Zombie createZombie(ServerLevel level, UUID uuid) {
        Zombie z = new Zombie(level);
        z.setUUID(uuid);
        z.setNoAi(true);
        z.setNoGravity(true);
        z.setPersistenceRequired();
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        z.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(z);
        return z;
    }

    private static void setDrownedTimer(Zombie z, int ticks) {
        CompoundTag tag = new CompoundTag();
        z.saveWithoutId(tag);
        tag.putInt("DrownedConversionTime", ticks);
        z.load(tag);
    }

    private static void recordZombieState(ScenarioContext ctx, String caseName, Zombie z) {
        CompoundTag after = new CompoundTag();
        z.saveWithoutId(after);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("removed", z.isRemoved());
        out.addProperty("drownedConversionTime", after.getInt("DrownedConversionTime"));
        ctx.recordReturn("Zombie.tick", out);
    }
}
