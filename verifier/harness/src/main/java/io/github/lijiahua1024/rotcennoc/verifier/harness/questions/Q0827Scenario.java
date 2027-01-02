package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0827: {@code net/minecraft/world/entity/animal/Sheep#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Sheep.java.patch#2.1}:
 * disabling the vanilla shears branch ({@code if (false && itemstack.getItem() == Items.SHEARS)})
 * because Forge moves shearing to {@code IForgeShearable#onSheared}.
 */
public final class Q0827Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0827";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0827Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Sheep sheep = EntityType.SHEEP.create(level);
        if (sheep == null) {
            throw new IllegalStateException("Failed to create Sheep");
        }
        sheep.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        sheep.setNoAi(true);
        sheep.setNoGravity(true);
        sheep.setSheared(false);
        try {
            ItemStack shears = new ItemStack(Items.SHEARS);
            player.setItemInHand(InteractionHand.MAIN_HAND, shears);
            InteractionResult result = sheep.mobInteract(player, InteractionHand.MAIN_HAND);
            JsonObject out = new JsonObject();
            out.addProperty("result", result.name());
            out.addProperty("sheared", sheep.isSheared());
            out.addProperty("shearsDamage", player.getItemInHand(InteractionHand.MAIN_HAND).getDamageValue());
            ctx.recordReturn("Sheep.mobInteract", out);
        } finally {
            player.getInventory().clearContent();
            sheep.discard();
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                item.discard();
            }
        }
    }
}
