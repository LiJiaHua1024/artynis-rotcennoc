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
import net.minecraft.tags.TagKey;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q0956: {@code net/minecraft/world/entity/vehicle/AbstractMinecart#getPosOffs}.
 *
 * <p>Covers {@code AbstractMinecart.java.patch#14.1}: calling
 * {@code getRailDirection(state, level, pos, this)} instead of reading the rail's {@code SHAPE}
 * property directly.
 */
public final class Q0956Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0956_redirect_rail");

    @Override
    public String questionId() {
        return "Q0956";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customRail = getOrRegisterCustomRail();
        BlockPos pos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(pos);
        Minecart cart = new Minecart(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);

        // Temporarily add customRail to BlockTags.RAILS so BaseRailBlock.isRail(state) returns true.
        MappedRegistry<Block> blockReg = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        Map<TagKey<Block>, List<Holder<Block>>> origTags = new LinkedHashMap<>();
        blockReg.getTags().forEach(pair -> origTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
        Map<TagKey<Block>, List<Holder<Block>>> updatedTags = new LinkedHashMap<>(origTags);
        List<Holder<Block>> rails = new ArrayList<>(updatedTags.getOrDefault(BlockTags.RAILS, List.of()));
        rails.add(customRail.builtInRegistryHolder());
        updatedTags.put(BlockTags.RAILS, rails);

        try {
            blockReg.bindTags(updatedTags);
            // RailBlock state has SHAPE=NORTH_SOUTH, but Forge getRailDirection returns EAST_WEST (#14.1).
            level.setBlock(pos, customRail.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), 2);
            Vec3 result = cart.getPosOffs(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.4);

            JsonObject out = new JsonObject();
            out.addProperty("case", "custom_rail_direction");
            out.addProperty("isNull", result == null);
            if (result != null) {
                out.addProperty("dx", NbtJson.d(result.x - (pos.getX() + 0.5)));
                out.addProperty("dz", NbtJson.d(result.z - (pos.getZ() + 0.5)));
            }
            ctx.recordReturn("AbstractMinecart.getPosOffs", out);

            // Vanilla rail branch for coverage.
            level.setBlock(pos, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), 2);
            Vec3 vanillaResult = cart.getPosOffs(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.4);
            JsonObject vOut = new JsonObject();
            vOut.addProperty("case", "vanilla_rail");
            vOut.addProperty("isNull", vanillaResult == null);
            if (vanillaResult != null) {
                vOut.addProperty("dx", NbtJson.d(vanillaResult.x - (pos.getX() + 0.5)));
                vOut.addProperty("dz", NbtJson.d(vanillaResult.z - (pos.getZ() + 0.5)));
            }
            ctx.recordReturn("AbstractMinecart.getPosOffs", vOut);
        } finally {
            blockReg.bindTags(origTags);
            cart.discard();
            level.setBlock(pos, prev, 2);
        }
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
            Block custom = new RailBlock(BlockBehaviour.Properties.copy(Blocks.RAIL)) {
                @Override
                public RailShape getRailDirection(BlockState state, BlockGetter world, BlockPos p, AbstractMinecart cart) {
                    return RailShape.EAST_WEST;
                }
            };
            blockReg.register(CUSTOM_RAIL_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
