package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.vehicle.ChestBoat;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.level.GameType;

/**
 * Q0972: {@code net/minecraft/world/entity/vehicle/ContainerEntity#m_219949_} (unpackChestVehicleLootTable).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/ContainerEntity.java.patch#1.1}:
 * attaches {@code LootContextParams.KILLER_ENTITY} when {@code this instanceof AbstractMinecartContainer}.
 */
public final class Q0972Scenario implements QuestionScenario {
    private static final ResourceLocation DUNGEON_LOOT =
            new ResourceLocation("minecraft", "chests/simple_dungeon");

    @Override
    public String questionId() {
        return "Q0972";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0972Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        MinecartChest cart = new MinecartChest(level,
                QuestionArena.ORIGIN.getX() + 0.5D,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D);
        ChestBoat boat = new ChestBoat(level,
                QuestionArena.ORIGIN.getX() + 2.5D,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D);
        try {
            cart.setLootTable(DUNGEON_LOOT, 42L);
            cart.unpackChestVehicleLootTable(player);
            record(ctx, "minecart_chest", !cart.isEmpty());

            boat.setLootTable(DUNGEON_LOOT);
            boat.setLootTableSeed(42L);
            boat.unpackChestVehicleLootTable(player);
            record(ctx, "chest_boat", !boat.isEmpty());
        } finally {
            cart.discard();
            boat.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean hasLoot) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasLoot", hasLoot);
        ctx.recordReturn("ContainerEntity.unpackChestVehicleLootTable", out);
    }
}
