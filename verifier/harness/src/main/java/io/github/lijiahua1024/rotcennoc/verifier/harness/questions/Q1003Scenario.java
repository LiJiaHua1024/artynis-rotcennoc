package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.HorseInventoryMenu;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q1003: {@code net/minecraft/world/inventory/HorseInventoryMenu#stillValid}.
 *
 * <p>Covers {@code HorseInventoryMenu.java.patch#1.1}: using
 * {@code player.getAttributeValue(ForgeMod.ENTITY_REACH.get()) + 5} instead of constant
 * {@code 8.0F}, and exercises every short-circuit edge of the four-term {@code &&} check.
 */
public final class Q1003Scenario implements QuestionScenario {
    private static final UUID REACH_MOD_UUID = UUID.fromString("00000000-0000-4000-8000-000000001003");

    @Override
    public String questionId() {
        return "Q1003";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1003Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        AttributeInstance reachAttr = player.getAttribute(ForgeMod.ENTITY_REACH.get());
        if (reachAttr == null) {
            JsonObject missing = new JsonObject();
            missing.addProperty("reachAttributeMissing", true);
            ctx.recordReturn("HorseInventoryMenu.stillValid", missing);
            return;
        }
        reachAttr.removeModifier(REACH_MOD_UUID);

        final boolean[] inventoryChanged = new boolean[]{false};
        final boolean[] containerValid = new boolean[]{true};
        Horse horse = new Horse(EntityType.HORSE, level) {
            @Override
            public boolean hasInventoryChanged(Container container) {
                return inventoryChanged[0];
            }
        };
        SimpleContainer horseContainer = new SimpleContainer(2) {
            @Override
            public boolean stillValid(Player p) {
                return containerValid[0];
            }
        };
        HorseInventoryMenu menu = new HorseInventoryMenu(1, player.getInventory(), horseContainer, horse);

        double px = QuestionArena.ORIGIN.getX() + 0.5;
        double py = QuestionArena.ORIGIN.getY();
        double pz = QuestionArena.ORIGIN.getZ() + 0.5;
        player.setPos(px, py, pz);

        try {
            // Case 1: 1st && term false (hasInventoryChanged == true).
            inventoryChanged[0] = true;
            containerValid[0] = true;
            horse.setPos(px + 2.0, py, pz);
            recordCase(ctx, "inventory_changed", menu.stillValid(player));

            // Case 2: 2nd && term false (horseContainer.stillValid == false).
            inventoryChanged[0] = false;
            containerValid[0] = false;
            horse.setPos(px + 2.0, py, pz);
            recordCase(ctx, "container_invalid", menu.stillValid(player));

            // Case 3: Default reach (3.0 + 5.0 = 8.0), distance 7.0 -> true.
            inventoryChanged[0] = false;
            containerValid[0] = true;
            horse.setPos(px + 7.0, py, pz);
            recordCase(ctx, "default_reach_in_range", menu.stillValid(player));

            // Case 4: Default reach (8.0), distance 9.0 -> false (4th && term false).
            horse.setPos(px + 9.0, py, pz);
            recordCase(ctx, "default_reach_out_of_range", menu.stillValid(player));

            // Case 5: Extended ENTITY_REACH (+4.0 -> reach = 12.0), distance 10.0 -> true on Forge, false on vanilla.
            reachAttr.addTransientModifier(new AttributeModifier(
                    REACH_MOD_UUID, "q1003_entity_reach", 4.0D, AttributeModifier.Operation.ADDITION));
            horse.setPos(px + 10.0, py, pz);
            recordCase(ctx, "extended_reach_in_range", menu.stillValid(player));

            // Case 6: Extended reach (12.0), distance 14.0 -> false.
            horse.setPos(px + 14.0, py, pz);
            recordCase(ctx, "extended_reach_out_of_range", menu.stillValid(player));

            // Case 7: 3rd && term false (horse.isAlive() == false).
            reachAttr.removeModifier(REACH_MOD_UUID);
            horse.setPos(px + 2.0, py, pz);
            horse.discard();
            recordCase(ctx, "horse_dead", menu.stillValid(player));
        } finally {
            reachAttr.removeModifier(REACH_MOD_UUID);
            horse.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean valid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillValid", valid);
        ctx.recordReturn("HorseInventoryMenu.stillValid", out);
    }
}
