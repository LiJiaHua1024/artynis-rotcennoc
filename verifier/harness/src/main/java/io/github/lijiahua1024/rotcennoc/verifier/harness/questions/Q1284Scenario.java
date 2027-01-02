package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1284: {@code net/minecraft/world/level/block/TntBlock#m_6227_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/TntBlock.java.patch#5.1}:
 * {@code onCaughtFire(state, level, pos, hit.getDirection(), player);}.
 */
public final class Q1284Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TNT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1284_custom_tnt");

    @Override
    public String questionId() {
        return "Q1284";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        TntBlock customTnt = getOrRegisterCustomTnt();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1284Player", QuestionArena.ORIGIN.offset(2, 0, 0), GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(level, player, customTnt, "flint_and_steel_survival", GameType.SURVIVAL,
                    new ItemStack(Items.FLINT_AND_STEEL), Direction.EAST, currentCase, ctx);
            runCase(level, player, customTnt, "fire_charge_survival", GameType.SURVIVAL,
                    new ItemStack(Items.FIRE_CHARGE), Direction.UP, currentCase, ctx);
            runCase(level, player, customTnt, "flint_and_steel_creative", GameType.CREATIVE,
                    new ItemStack(Items.FLINT_AND_STEEL), Direction.NORTH, currentCase, ctx);
            runCase(level, player, customTnt, "stick_noop", GameType.SURVIVAL,
                    new ItemStack(Items.STICK), Direction.DOWN, currentCase, ctx);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, TntBlock tnt, String caseName,
                                GameType gameType, ItemStack tool, Direction face,
                                String[] currentCase, ScenarioContext ctx) {
        currentCase[0] = caseName;
        player.gameMode.changeGameModeForPlayer(gameType);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        BlockPos pos = QuestionArena.ORIGIN;
        level.setBlock(pos, tnt.defaultBlockState(), 3);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);

        try {
            InteractionResult result = tnt.use(level.getBlockState(pos), level, pos, player,
                    InteractionHand.MAIN_HAND, hit);
            List<PrimedTnt> primed = level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX);
            ItemStack after = player.getItemInHand(InteractionHand.MAIN_HAND);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("result", result.name());
            out.addProperty("blockNowAir", level.getBlockState(pos).isAir());
            out.addProperty("primedTntCount", primed.size());
            out.addProperty("itemCountAfter", after.getCount());
            out.addProperty("itemDamageAfter", after.getDamageValue());
            ctx.recordReturn("TntBlock.use", out);
        } finally {
            for (PrimedTnt pt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
                pt.discard();
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static TntBlock getOrRegisterCustomTnt() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_TNT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_TNT_ID) && existing instanceof TntBlock tnt) {
            return tnt;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            TntBlock tnt = new TntBlock(BlockBehaviour.Properties.copy(Blocks.TNT)) {
                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos,
                                         Direction face, LivingEntity igniter) {
                    TestHooks.emit("Q1284.onCaughtFire",
                            "face", face == null ? "null" : face.name(),
                            "hasIgniter", igniter != null,
                            "igniterName", igniter == null ? "null" : igniter.getName().getString());
                    super.onCaughtFire(state, world, pos, face, igniter);
                }
            };
            blockReg.register(CUSTOM_TNT_ID, tnt);
            return tnt;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
