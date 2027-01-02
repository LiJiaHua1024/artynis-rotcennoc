package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0966: {@code net/minecraft/world/entity/vehicle/Boat#m_38377_} (getGroundFriction).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/Boat.java.patch#3.1}:
 * {@code blockstate.getFriction(this.level(), mutablePos, this)} instead of {@code blockstate.getBlock().getFriction()}.
 */
public final class Q0966Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0966_friction_block");

    @Override
    public String questionId() {
        return "Q0966";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block customBlock = getOrRegisterCustomFrictionBlock();
        try {
            runCase(level, "custom_friction_block", customBlock.defaultBlockState(), ctx);
            runCase(level, "vanilla_ice", Blocks.ICE.defaultBlockState(), ctx);
            runCase(level, "vanilla_stone", Blocks.STONE.defaultBlockState(), ctx);
            runCase(level, "air_below", Blocks.AIR.defaultBlockState(), ctx);
        } finally {
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, BlockState floorState, ScenarioContext ctx) {
        BlockPos origin = QuestionArena.ORIGIN;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), floorState, 3);
            }
        }
        Boat boat = new Boat(EntityType.BOAT, level);
        boat.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
        try {
            float friction = boat.getGroundFriction();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("friction", NbtJson.f(friction));
            ctx.recordReturn("Boat.getGroundFriction", out);
        } finally {
            boat.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomFrictionBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public float getFriction(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return 0.95F;
                }
            };
            blockReg.register(CUSTOM_BLOCK_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
