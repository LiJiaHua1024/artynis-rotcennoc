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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.Arrow;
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
 * Q1282: {@code net/minecraft/world/level/block/TntBlock#m_5581_} (onProjectileHit).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/TntBlock.java.patch#6.1}:
 * calls {@code onCaughtFire(state, level, pos, null, igniter)} instead of direct {@code explode(...)}.
 */
public final class Q1282Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TNT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1282_custom_tnt");
    private static final BlockPos TNT_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1282";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TntBlock customTnt = getOrRegisterCustomTnt();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1282Player", QuestionArena.ORIGIN.west(2), GameType.SURVIVAL, ctx);
        cleanup(level);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            BlockHitResult hit = new BlockHitResult(
                    new Vec3(TNT_POS.getX() + 0.5D, TNT_POS.getY() + 1.0D, TNT_POS.getZ() + 0.5D),
                    Direction.UP, TNT_POS, false);

            // Case 1: burning arrow owned by player -> Forge calls onCaughtFire with igniter=player.
            runCase(ctx, level, currentCase, "burning_player_arrow", customTnt, hit, true, player);

            // Case 2: burning arrow without owner -> Forge calls onCaughtFire with igniter=null.
            runCase(ctx, level, currentCase, "burning_unowned_arrow", customTnt, hit, true, null);

            // Case 3: non-burning arrow -> neither onCaughtFire nor explode triggers.
            runCase(ctx, level, currentCase, "cold_arrow", customTnt, hit, false, player);
        } finally {
            cleanup(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String[] currentCase,
                                String caseName, TntBlock tnt, BlockHitResult hit,
                                boolean burning, ServerPlayer owner) {
        currentCase[0] = caseName;
        level.setBlock(TNT_POS, tnt.defaultBlockState(), 3);
        Arrow arrow = new Arrow(EntityType.ARROW, level);
        try {
            if (owner != null) {
                arrow.setOwner(owner);
            }
            if (burning) {
                arrow.setSecondsOnFire(20);
            }
            tnt.onProjectileHit(level, level.getBlockState(TNT_POS), hit, arrow);

            List<PrimedTnt> primed = level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("tntAir", level.getBlockState(TNT_POS).isAir());
            out.addProperty("primedCount", primed.size());
            ctx.recordReturn("TntBlock.onProjectileHit", out);
            for (PrimedTnt p : primed) {
                p.discard();
            }
        } finally {
            arrow.discard();
        }
    }

    private static void cleanup(ServerLevel level) {
        for (PrimedTnt tnt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
            tnt.discard();
        }
        level.setBlock(TNT_POS, Blocks.AIR.defaultBlockState(), 3);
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
            TntBlock custom = new TntBlock(BlockBehaviour.Properties.copy(Blocks.TNT)) {
                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos,
                                         Direction face, LivingEntity igniter) {
                    TestHooks.emit(
                            "Q1282.onCaughtFire",
                            "faceNull", face == null,
                            "igniterNull", igniter == null,
                            "igniterIsPlayer", igniter instanceof ServerPlayer
                    );
                    super.onCaughtFire(state, world, pos, face, igniter);
                }
            };
            blockReg.register(CUSTOM_TNT_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
