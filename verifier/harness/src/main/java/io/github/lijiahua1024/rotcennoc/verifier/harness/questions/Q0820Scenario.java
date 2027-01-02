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
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.MushroomCow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.util.List;

/**
 * Q0820: {@code net/minecraft/world/entity/animal/MushroomCow#m_6071_} (mobInteract).
 *
 * <p>Covers {@code MushroomCow.java.patch#2.1}: disabling the vanilla inline shears branch
 * ({@code false && itemstack.getItem() == Items.SHEARS && this.readyForShearing()}) because
 * shearing moved to {@code IForgeShearable#onSheared}.
 */
public final class Q0820Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0820";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0820Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        MushroomCow cow = EntityType.MOOSHROOM.create(level);
        if (cow == null) {
            throw new IllegalStateException("Failed to create MushroomCow");
        }
        cow.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        cow.setNoAi(true);
        cow.setNoGravity(true);
        level.addFreshEntity(cow);

        try {
            ItemStack shears = new ItemStack(Items.SHEARS);
            player.setItemInHand(InteractionHand.MAIN_HAND, shears);

            // On Forge, mobInteract skips inline shearing and returns PASS; cow remains unremoved.
            // On revert, vanilla shears the mooshroom into a Cow and spawns mushrooms.
            InteractionResult result = cow.mobInteract(player, InteractionHand.MAIN_HAND);
            List<Cow> plainCows = level.getEntitiesOfClass(Cow.class, QuestionArena.ARENA_BOX,
                    c -> c.getType() == EntityType.COW);

            JsonObject out = new JsonObject();
            out.addProperty("result", result.name());
            out.addProperty("mooshroomRemoved", cow.isRemoved());
            out.addProperty("plainCowCount", plainCows.size());
            out.addProperty("shearsDamage", player.getItemInHand(InteractionHand.MAIN_HAND).getDamageValue());
            ctx.recordReturn("MushroomCow.mobInteract", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            if (!cow.isRemoved()) {
                cow.discard();
            }
            for (Cow plainCow : level.getEntitiesOfClass(Cow.class, QuestionArena.ARENA_BOX,
                    c -> c.getType() == EntityType.COW)) {
                plainCow.discard();
            }
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                item.discard();
            }
        }
    }
}
