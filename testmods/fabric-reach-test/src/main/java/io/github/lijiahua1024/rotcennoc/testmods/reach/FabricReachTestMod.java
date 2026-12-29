package io.github.lijiahua1024.rotcennoc.testmods.reach;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Fabric-side test mod for Task 13 reach-distance structure preservation.
 * The injections intentionally use the same kinds of vanilla anchors as pehkui and
 * reach-entity-attributes; each one doubles or quadruples the applicable reach so
 * removing it must change deterministic behavior.
 */
public final class FabricReachTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_reach";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    public static final class RaycastAccessItem extends Item {
        public RaycastAccessItem(Properties properties) {
            super(properties);
        }

        public static BlockHitResult raycastAccess(Level level, Player player, ClipContext.Fluid fluid) {
            return getPlayerPOVHitResult(level, player, fluid);
        }
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.reach.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        Set<String> groups = parseGroups(System.getProperty("artynis.reach.groups", "all"));
        JsonObject root = new JsonObject();
        boolean ranServerGroup = false;
        try {
            if (groups.contains("all") || groups.contains("rserver")) {
                root.add("rserver", runServerReachGroup(server));
                ranServerGroup = true;
            }
            if (!ranServerGroup) {
                return;
            }
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[REACH-FABRIC] Wrote report for groups={} -> {}", groups, outPath);
        } catch (Throwable t) {
            LOGGER.error("[REACH-FABRIC] Failed executing Fabric reach test", t);
            try {
                JsonObject err = new JsonObject();
                err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
                Path outPath = Path.of(outProp);
                if (outPath.getParent() != null) {
                    Files.createDirectories(outPath.getParent());
                }
                Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                // Best-effort error file write before halt.
            }
        } finally {
            if (ranServerGroup && "true".equalsIgnoreCase(System.getProperty("artynis.reach.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private JsonObject runServerReachGroup(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos base = new BlockPos(1400, 100, 1400);
        for (int x = 1388; x <= 1412; x++) {
            for (int z = 1388; z <= 1412; z++) {
                level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 100; y <= 106; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        for (var entity : level.getEntities((net.minecraft.world.entity.Entity) null, new AABB(base).inflate(16.0), e -> true)) {
            entity.discard();
        }

        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000001316"), "FabricReachPlayer"));
        attachDummyConnection(server, player);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1394.5, 100.0, 1400.5);
        player.setYRot(-90.0f);
        player.setXRot(0.0f);

        JsonObject out = new JsonObject();
        Sheep sheep = null;
        try {
            BlockPos chestPos = new BlockPos(1404, 100, 1400);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            BlockEntity chest = level.getBlockEntity(chestPos);
            if (chest == null) {
                throw new IllegalStateException("missing chest block entity");
            }
            boolean containerFar = Container.stillValidBlockEntity(chest, player);
            out.addProperty("container_far", containerFar);

            BlockPos rayFarPos = new BlockPos(1402, 101, 1400);
            level.setBlock(rayFarPos, Blocks.STONE.defaultBlockState(), 3);
            BlockHitResult rayHit = RaycastAccessItem.raycastAccess(level, player, ClipContext.Fluid.NONE);
            String rayResult = rayHit.getType().name() + "|" + rayHit.getBlockPos().toShortString();
            out.addProperty("raycast_far", rayResult);
            level.setBlock(rayFarPos, Blocks.AIR.defaultBlockState(), 3);

            BlockPos leverBase = new BlockPos(1401, 100, 1400);
            BlockPos leverPos = new BlockPos(1401, 101, 1400);
            level.setBlock(leverBase, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(leverPos, Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.POWERED, false), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            BlockHitResult leverHit = new BlockHitResult(Vec3.atCenterOf(leverPos), Direction.UP, leverPos, false);
            player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, leverHit, 0));
            boolean leverPowered = level.getBlockState(leverPos).getValue(BlockStateProperties.POWERED);
            out.addProperty("useitem_lever_powered", leverPowered);

            sheep = EntityType.SHEEP.create(level);
            sheep.setPos(1402.0, 100.0, 1400.5);
            sheep.setNoGravity(true);
            sheep.setNoAi(true);
            sheep.setColor(DyeColor.WHITE);
            level.addFreshEntity(sheep);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.RED_DYE));
            player.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(sheep, false, InteractionHand.MAIN_HAND));
            String sheepColor = sheep.getColor().getName();
            out.addProperty("interact_sheep_color", sheepColor);

            BlockPos torchFarPos = new BlockPos(1401, 101, 1401);
            level.setBlock(new BlockPos(1401, 100, 1401), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(torchFarPos, Blocks.TORCH.defaultBlockState(), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.gameMode.handleBlockBreakAction(torchFarPos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                    Direction.UP, level.getMaxBuildHeight(), 0);
            String torchAfter = BuiltInRegistries.BLOCK.getKey(level.getBlockState(torchFarPos).getBlock()).toString();
            out.addProperty("break_torch_after", torchAfter);

            boolean ok = containerFar
                    && rayResult.startsWith("BLOCK|1402, 101, 1400")
                    && leverPowered
                    && "red".equals(sheepColor)
                    && "minecraft:air".equals(torchAfter);
            out.addProperty("ok", ok);
            return out;
        } finally {
            if (sheep != null) {
                sheep.discard();
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static void attachDummyConnection(MinecraftServer server, ServerPlayer player) {
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
            }
        };
        player.connection = new ServerGamePacketListenerImpl(server, conn, player);
    }

    private static Set<String> parseGroups(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of("all");
        }
        return new LinkedHashSet<>(Arrays.asList(csv.split(",")));
    }
}
