package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1012: {@code net/minecraft/world/item/BlockItem#m_40576_} (place).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BlockItem.java.patch#1.1}:
 * using context-sensitive {@code getSoundType(level, pos, player)} and {@code getPlaceSound(state, level, pos, player)}.
 */
public final class Q1012Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1012_custom_place_sound_block");
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1012_custom_place_sound_item");
    private static final BlockPos SUPPORT_POS = QuestionArena.ORIGIN.below();
    private static final BlockPos PLACE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1012";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomBlock();
        BlockItem customItem = getOrRegisterCustomBlockItem(customBlock);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1012Player", PLACE_POS.south(2), GameType.SURVIVAL, ctx);

        final boolean[] active = new boolean[]{false};
        final String[] playedSound = new String[]{"none"};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtPosition event) -> {
                if (active[0] && event.getSound() != null) {
                    playedSound[0] = event.getSound().value().getLocation().toString();
                }
            });

            level.setBlock(SUPPORT_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(PLACE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockHitResult hit = new BlockHitResult(
                    new Vec3(SUPPORT_POS.getX() + 0.5, SUPPORT_POS.getY() + 1.0, SUPPORT_POS.getZ() + 0.5),
                    Direction.UP, SUPPORT_POS, false);
            BlockPlaceContext placeCtx = new BlockPlaceContext(
                    player, InteractionHand.MAIN_HAND, new ItemStack(customItem), hit);

            active[0] = true;
            InteractionResult result = customItem.place(placeCtx);
            active[0] = false;

            JsonObject out = new JsonObject();
            out.addProperty("result", result.name());
            out.addProperty("playedSound", playedSound[0]);
            ctx.recordReturn("BlockItem.place", out);
        } finally {
            level.setBlock(PLACE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return SoundType.ANVIL;
                }
            };
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static BlockItem getOrRegisterCustomBlockItem(Block block) {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing instanceof BlockItem bi) {
            return bi;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            BlockItem bi = new BlockItem(block, new Item.Properties());
            itemReg.register(CUSTOM_ITEM_ID, bi);
            return bi;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
