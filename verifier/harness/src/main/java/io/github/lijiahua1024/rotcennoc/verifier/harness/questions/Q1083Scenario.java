package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.IForgeShearable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Q1083: {@code net/minecraft/world/item/ShearsItem#m_6880_} (interactLivingEntity).
 *
 * <p>Covers {@code ShearsItem.java.patch#1.1}: shearing {@link IForgeShearable} entities,
 * dropping returned items, and damaging the shears.
 */
public final class Q1083Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID SHEAR_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001083");
    private static final UUID PLAIN_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001084");

    @Override
    public String questionId() {
        return "Q1083";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1083Player", BASE, GameType.SURVIVAL, ctx);
        ShearablePig shearablePig = new ShearablePig(level);
        shearablePig.setUUID(SHEAR_PIG_UUID);
        shearablePig.setNoAi(true);
        shearablePig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(shearablePig);

        Pig plainPig = EntityType.PIG.create(level);
        plainPig.setUUID(PLAIN_PIG_UUID);
        plainPig.setNoAi(true);
        plainPig.moveTo(BASE.getX() + 2.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(plainPig);

        try {
            // Case 1: shearable == true -> spawns diamond x2, damages shears, returns SUCCESS.
            shearablePig.getPersistentData().putBoolean("noshear", false);
            runCase(ctx, level, player, shearablePig, "shearable_true");

            // Case 2: shearable == false -> no drops, no damage, returns SUCCESS.
            shearablePig.getPersistentData().putBoolean("noshear", true);
            runCase(ctx, level, player, shearablePig, "shearable_false");

            // Case 3: non-IForgeShearable entity -> returns PASS.
            runCase(ctx, level, player, plainPig, "not_shearable_entity");
        } finally {
            discardDrops(level);
            shearablePig.discard();
            plainPig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                Pig target, String caseName) {
        discardDrops(level);
        ItemStack shears = new ItemStack(Items.SHEARS);
        player.setItemInHand(InteractionHand.MAIN_HAND, shears);
        InteractionResult result = Items.SHEARS.interactLivingEntity(shears, player, target, InteractionHand.MAIN_HAND);

        List<String> dropped = new ArrayList<>();
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, scanBox())) {
            dropped.add(BuiltInRegistries.ITEM.getKey(item.getItem().getItem()) + "x" + item.getItem().getCount());
            item.discard();
        }
        Collections.sort(dropped);
        JsonArray arr = new JsonArray();
        for (String d : dropped) {
            arr.add(d);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("shearsDamage", shears.getDamageValue());
        out.add("drops", arr);
        ctx.recordReturn("ShearsItem.interactLivingEntity", out);
    }

    private static AABB scanBox() {
        return new AABB(BASE).inflate(10.0);
    }

    private static void discardDrops(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, scanBox())) {
            item.discard();
        }
    }

    private static final class ShearablePig extends Pig implements IForgeShearable {
        ShearablePig(Level level) {
            super(EntityType.PIG, level);
        }

        @Override
        public boolean isShearable(ItemStack item, Level level, BlockPos pos) {
            return !this.getPersistentData().getBoolean("noshear");
        }

        @Override
        public List<ItemStack> onSheared(Player player, ItemStack item, Level level, BlockPos pos, int fortune) {
            return List.of(new ItemStack(Items.DIAMOND, 2));
        }
    }
}
