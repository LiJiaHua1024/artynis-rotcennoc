package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Q0958: {@code net/minecraft/world/entity/vehicle/AbstractMinecart#m_38179_} (getPos).
 *
 * <p>Covers {@code AbstractMinecart.java.patch#15.1}: calling
 * {@code BaseRailBlock.getRailDirection(state, level, pos, this)} instead of reading the
 * {@code RailShape} blockstate property directly.
 */
public final class Q0958Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0958_north_south_override_rail");
    private static final BlockPos POS = QuestionArena.ORIGIN;
    private static final UUID CART_UUID = UUID.fromString("00000000-0000-4000-8000-000000000958");

    @Override
    public String questionId() {
        return "Q0958";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customRail = getOrRegisterCustomRail();
        Holder.Reference<Block> railHolder = customRail.builtInRegistryHolder();
        railHolder.bindTags(Set.of(BlockTags.RAILS));
        Minecart cart = new Minecart(level, POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
        cart.setUUID(CART_UUID);
        level.addFreshEntity(cart);

        try {
            // Discriminator: custom rail stored as EAST_WEST but getRailDirection returns NORTH_SOUTH.
            runCase(ctx, level, cart, customRail.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST),
                    "custom_rail_ew_override_ns");
            // Vanilla rail baseline.
            runCase(ctx, level, cart, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST),
                    "vanilla_rail_ew");
            // No rail -> null.
            runCase(ctx, level, cart, Blocks.AIR.defaultBlockState(), "no_rail");
        } finally {
            railHolder.bindTags(List.of());
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            cart.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Minecart cart,
                                BlockState state, String caseName) {
        level.setBlock(POS, state, Block.UPDATE_CLIENTS);
        Vec3 snapped = cart.getPos(POS.getX() + 0.2, POS.getY() + 0.1, POS.getZ() + 0.8);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", snapped == null);
        if (snapped != null) {
            out.addProperty("dx", NbtJson.d(snapped.x - POS.getX()));
            out.addProperty("dy", NbtJson.d(snapped.y - POS.getY()));
            out.addProperty("dz", NbtJson.d(snapped.z - POS.getZ()));
        }
        ctx.recordReturn("AbstractMinecart.getPos", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new RailBlock(BlockBehaviour.Properties.copy(Blocks.RAIL)) {
                @Override
                public RailShape getRailDirection(BlockState state, BlockGetter level, BlockPos pos,
                                                  AbstractMinecart cart) {
                    return RailShape.NORTH_SOUTH;
                }
            };
            blockReg.register(CUSTOM_RAIL_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
