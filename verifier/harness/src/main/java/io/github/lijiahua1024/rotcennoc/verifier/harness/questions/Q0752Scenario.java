package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingGetProjectileEvent;

import java.util.function.Consumer;

/**
 * Q0752: {@code net/minecraft/world/entity/LivingEntity#m_6298_} (getProjectile).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#61.1}:
 * delegates to {@code ForgeHooks.getProjectile(this, shootable, ItemStack.EMPTY)}.
 */
public final class Q0752Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0752";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final boolean[] override = new boolean[]{false};
            events.on((Consumer<LivingGetProjectileEvent>) event -> {
                if (event.getEntity() == pig) {
                    JsonObject ev = new JsonObject();
                    ev.addProperty("override", override[0]);
                    ev.add("weapon", NbtJson.itemStack(event.getProjectileWeaponItemStack()));
                    ev.add("projectileBefore", NbtJson.itemStack(event.getProjectileItemStack()));
                    ctx.recordEvent("LivingGetProjectileEvent", ev);
                    if (override[0]) {
                        event.setProjectileItemStack(new ItemStack(Items.ARROW));
                    }
                }
            });

            // Case 1: listener overrides projectile to ARROW.
            override[0] = true;
            ItemStack overridden = pig.getProjectile(new ItemStack(Items.BOW));
            record(ctx, "override_arrow", overridden);

            // Case 2: listener leaves projectile empty.
            override[0] = false;
            ItemStack untouched = pig.getProjectile(new ItemStack(Items.BOW));
            record(ctx, "no_override", untouched);
        } finally {
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("result", NbtJson.itemStack(result));
        ctx.recordReturn("LivingEntity.getProjectile", out);
    }
}
