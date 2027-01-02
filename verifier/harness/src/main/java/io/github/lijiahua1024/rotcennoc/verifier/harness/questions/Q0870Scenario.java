package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingGetProjectileEvent;

import java.util.UUID;

/**
 * Q0870: {@code net/minecraft/world/entity/monster/Monster#m_6298_} (getProjectile).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/entity/monster/Monster.java.patch}:
 * {@code #1.1} (ProjectileWeaponItem branch) and {@code #1.2} (non-weapon branch).
 */
public final class Q0870Scenario implements QuestionScenario {
    private static final UUID SKELETON_UUID = UUID.fromString("00000000-0000-4000-8000-000000000870");

    @Override
    public String questionId() {
        return "Q0870";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Skeleton skeleton = new Skeleton(EntityType.SKELETON, level);
        skeleton.setUUID(SKELETON_UUID);
        skeleton.setNoAi(true);

        final String[] currentCase = new String[]{""};
        final ItemStack[] overrideAmmo = new ItemStack[]{null};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingGetProjectileEvent event) -> {
                if (event.getEntity() != skeleton || currentCase[0].isEmpty()) {
                    return;
                }
                if (overrideAmmo[0] != null) {
                    event.setProjectileItemStack(overrideAmmo[0].copy());
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("projectile",
                        BuiltInRegistries.ITEM.getKey(event.getProjectileItemStack().getItem()).toString());
                ctx.recordEvent("LivingGetProjectileEvent", ev);
            });

            runCase(ctx, skeleton, currentCase, overrideAmmo, "bow_default",
                    new ItemStack(Items.BOW), null);
            runCase(ctx, skeleton, currentCase, overrideAmmo, "bow_override",
                    new ItemStack(Items.BOW), new ItemStack(Items.SPECTRAL_ARROW));
            skeleton.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SPECTRAL_ARROW));
            runCase(ctx, skeleton, currentCase, overrideAmmo, "bow_held_arrow",
                    new ItemStack(Items.BOW), null);
            skeleton.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            runCase(ctx, skeleton, currentCase, overrideAmmo, "stick_default",
                    new ItemStack(Items.STICK), null);
            runCase(ctx, skeleton, currentCase, overrideAmmo, "stick_override",
                    new ItemStack(Items.STICK), new ItemStack(Items.TIPPED_ARROW));
        } finally {
            skeleton.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Skeleton skeleton, String[] currentCase,
                                ItemStack[] overrideAmmo, String caseName,
                                ItemStack weapon, ItemStack setAmmo) {
        currentCase[0] = caseName;
        overrideAmmo[0] = setAmmo;
        ItemStack result = skeleton.getProjectile(weapon);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("item", BuiltInRegistries.ITEM.getKey(result.getItem()).toString());
        out.addProperty("empty", result.isEmpty());
        ctx.recordReturn("Monster.getProjectile", out);
    }
}
