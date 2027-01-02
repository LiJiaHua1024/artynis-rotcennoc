package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.ArrowLooseEvent;

import java.util.List;

/**
 * Q1033: {@code net/minecraft/world/item/CrossbowItem#m_40887_} (performShooting).
 *
 * <p>Covers {@code CrossbowItem.java.patch#1.1}:
 * {@code if (shooter instanceof Player player && ForgeEventFactory.onArrowLoose(stack, level, player, 1, true) < 0) return;}.
 */
public final class Q1033Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1033";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1033Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Pig mob = new Pig(EntityType.PIG, level);
        mob.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        mob.setNoAi(true);
        mob.setNoGravity(true);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelLoose = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ArrowLooseEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelLoose[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("charge", event.getCharge());
                data.addProperty("hasAmmo", event.hasAmmo());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("ArrowLooseEvent", data);
            });

            runCase(level, ctx, player, currentCase, cancelLoose, "player_allowed", false);
            runCase(level, ctx, player, currentCase, cancelLoose, "player_canceled", true);
            runCase(level, ctx, mob, currentCase, cancelLoose, "non_player_mob", false);
        } finally {
            clearArrows(level);
            mob.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, LivingEntity shooter,
                                String[] currentCase, boolean[] cancelLoose, String caseName, boolean cancel) {
        clearArrows(level);
        ItemStack crossbow = makeChargedCrossbow();
        shooter.setItemInHand(InteractionHand.MAIN_HAND, crossbow);
        currentCase[0] = caseName;
        cancelLoose[0] = cancel;

        CrossbowItem.performShooting(level, shooter, InteractionHand.MAIN_HAND, crossbow, 3.15F, 1.0F);

        List<AbstractArrow> arrows = level.getEntitiesOfClass(AbstractArrow.class, QuestionArena.ARENA_BOX);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("arrowsSpawned", arrows.size());
        out.addProperty("stillCharged", CrossbowItem.isCharged(crossbow));
        ctx.recordReturn("CrossbowItem.performShooting", out);

        clearArrows(level);
        shooter.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static ItemStack makeChargedCrossbow() {
        ItemStack crossbow = new ItemStack(Items.CROSSBOW);
        CompoundTag tag = crossbow.getOrCreateTag();
        tag.putBoolean("Charged", true);
        ListTag list = new ListTag();
        CompoundTag arrowTag = new CompoundTag();
        new ItemStack(Items.ARROW).save(arrowTag);
        list.add(arrowTag);
        tag.put("ChargedProjectiles", list);
        return crossbow;
    }

    private static void clearArrows(ServerLevel level) {
        for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, QuestionArena.ARENA_BOX)) {
            arrow.discard();
        }
    }
}
