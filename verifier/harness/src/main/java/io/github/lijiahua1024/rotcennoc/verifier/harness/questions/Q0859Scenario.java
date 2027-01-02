package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0859: {@code net/minecraft/world/entity/monster/EnderMan#m_32534_} (isLookingAtMe).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/EnderMan.java.patch#3.1}:
 * calling {@code ForgeHooks.shouldSuppressEnderManAnger(this, player, helmet)}.
 */
public final class Q0859Scenario implements QuestionScenario {
    private static final ResourceLocation MASK_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0859_ender_mask");

    @Override
    public String questionId() {
        return "Q0859";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Difficulty savedDiff = level.getDifficulty();
        Item mask = getOrRegisterMask();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0859Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        boolean playerAdded = false;
        try {
            // verify_forge_parity.py sets difficulty=peaceful while fast-catalog uses easy; pin NORMAL for EnderMan anger.
            server.setDifficulty(Difficulty.NORMAL, true);
            level.addNewPlayer(player);
            playerAdded = true;
            runCase(ctx, level, player, "custom_mask", new ItemStack(mask));
            runCase(ctx, level, player, "carved_pumpkin", new ItemStack(Items.CARVED_PUMPKIN));
            runCase(ctx, level, player, "no_helmet", ItemStack.EMPTY);
        } finally {
            player.getInventory().armor.set(3, ItemStack.EMPTY);
            if (playerAdded) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            server.setDifficulty(savedDiff, true);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                String caseName, ItemStack helmet) {
        EnderMan enderman = EntityType.ENDERMAN.create(level);
        if (enderman == null) {
            throw new IllegalStateException("Failed to create EnderMan");
        }
        try {
            double px = QuestionArena.ORIGIN.getX() + 0.5;
            double py = QuestionArena.ORIGIN.getY();
            double pz = QuestionArena.ORIGIN.getZ() + 0.5;
            player.setPos(px, py, pz);
            // Place enderman 6 blocks north, align player eye height to enderman eye height.
            enderman.setPos(px, py + (player.getEyeHeight() - enderman.getEyeHeight()), pz - 6.0);
            player.setYRot(180.0f);
            player.setYHeadRot(180.0f);
            player.setXRot(0.0f);
            player.yRotO = 180.0f;
            player.xRotO = 0.0f;
            player.getInventory().armor.set(3, helmet);
            level.addFreshEntity(enderman);

            boolean angry = false;
            for (int i = 0; i < 20; i++) {
                enderman.targetSelector.tick();
                if (enderman.getTarget() == player) {
                    angry = true;
                    break;
                }
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("angry", angry);
            ctx.recordReturn("EnderMan.isLookingAtMe", out);
        } finally {
            enderman.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterMask() {
        Item existing = ForgeRegistries.ITEMS.getValue(MASK_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(MASK_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isEnderMask(ItemStack stack, Player player, EnderMan enderman) {
                    return true;
                }
            };
            Registry.register(builtinItems, MASK_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
