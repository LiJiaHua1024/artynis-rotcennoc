package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0897: {@code net/minecraft/world/entity/monster/piglin/PiglinAi#m_34918_} (hasCrossbow).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/PiglinAi.java.patch#5.1}:
 * {@code return entity.isHolding(is -> is.getItem() instanceof CrossbowItem);}.
 */
public final class Q0897Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0897_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0897";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCrossbow = getOrRegisterCustomCrossbow();
        Player target = QuestionArena.createFakePlayer(
                server, level, "Q0897Target", QuestionArena.ORIGIN.offset(2, 0, 0), GameType.SURVIVAL, ctx);

        runCase(level, target, "custom_crossbow", new ItemStack(customCrossbow), ctx);
        runCase(level, target, "vanilla_crossbow", new ItemStack(Items.CROSSBOW), ctx);
        runCase(level, target, "stick", new ItemStack(Items.STICK), ctx);
    }

    @SuppressWarnings("unchecked")
    private static void runCase(ServerLevel level, Player target, String caseName, ItemStack weapon,
                                ScenarioContext ctx) {
        Piglin piglin = new Piglin(EntityType.PIGLIN, level);
        piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        piglin.setImmuneToZombification(true);
        piglin.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        try {
            Brain<Piglin> brain = (Brain<Piglin>) piglin.getBrain();
            brain.setMemory(MemoryModuleType.ATTACK_TARGET, target);
            brain.setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                    new NearestVisibleLivingEntities(piglin, List.of(target)));
            // Tick brain + entity AI via public Brain#tick (runs active FIGHT behaviors that query hasCrossbow).
            brain.setActiveActivityIfPossible(net.minecraft.world.entity.schedule.Activity.FIGHT);
            brain.tick(level, piglin);

            boolean hasWalkTarget = brain.hasMemoryValue(MemoryModuleType.WALK_TARGET);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("hasWalkTarget", hasWalkTarget);
            out.addProperty("zza", piglin.zza);
            out.addProperty("xxa", piglin.xxa);
            out.addProperty("speedMod", piglin.getMoveControl().getSpeedModifier());
            out.addProperty("walkTargetAway", hasWalkTarget
                    && brain.getMemory(MemoryModuleType.WALK_TARGET).get()
                    .getTarget().currentPosition().x < piglin.getX());
            ctx.recordReturn("PiglinAi.hasCrossbow", out);
        } finally {
            piglin.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
