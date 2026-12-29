package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** ServerPlayerGameMode#destroyBlock with random block, tool, game mode, player and event decisions. */
final class DestroyBlockCases implements RandomCases.CaseExecutor {
    private final MinecraftServer server;
    private final ServerLevel level;
    private final CaseRecorder rec;

    private BlockPos pos;
    private ServerPlayer player;
    private String breakAction;
    private int breakExp;
    private Boolean harvestCheck;

    private final Consumer<BlockEvent.BreakEvent> onBreak = event -> breakEvent(event);
    private final Consumer<PlayerEvent.HarvestCheck> onHarvestCheck = event -> harvestCheckEvent(event);
    private final Consumer<PlayerDestroyItemEvent> onDestroyItem = event -> destroyItemEvent(event);

    DestroyBlockCases(MinecraftServer server, ServerLevel level, CaseRecorder rec) {
        this.server = server;
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        // Forge pre-cancels some breaks (adventure, spectator, sword in creative); "uncancel" needs those too.
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, true, onBreak);
        MinecraftForge.EVENT_BUS.addListener(onHarvestCheck);
        MinecraftForge.EVENT_BUS.addListener(onDestroyItem);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onBreak);
        MinecraftForge.EVENT_BUS.unregister(onHarvestCheck);
        MinecraftForge.EVENT_BUS.unregister(onDestroyItem);
        TestHooks.reset();
        pos = null;
        player = null;
    }

    private void breakEvent(BlockEvent.BreakEvent event) {
        if (pos == null || !pos.equals(event.getPos())) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("block", CaseRecorder.id(event.getState().getBlock()));
        data.addProperty("player", event.getPlayer().getGameProfile().getName());
        data.addProperty("canceledIn", event.isCanceled());
        data.addProperty("expIn", event.getExpToDrop());
        switch (breakAction) {
            case "cancel" -> event.setCanceled(true);
            case "uncancel" -> event.setCanceled(false);
            case "setExp" -> event.setExpToDrop(breakExp);
            default -> {
            }
        }
        data.addProperty("canceledOut", event.isCanceled());
        data.addProperty("expOut", event.getExpToDrop());
        rec.event("BlockEvent.BreakEvent", data);
    }

    private void harvestCheckEvent(PlayerEvent.HarvestCheck event) {
        if (player == null || event.getEntity() != player) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("block", CaseRecorder.id(event.getTargetBlock().getBlock()));
        data.addProperty("in", event.canHarvest());
        if (harvestCheck != null) {
            event.setCanHarvest(harvestCheck);
        }
        data.addProperty("out", event.canHarvest());
        rec.event("PlayerEvent.HarvestCheck", data);
    }

    private void destroyItemEvent(PlayerDestroyItemEvent event) {
        if (player == null || event.getEntity() != player) {
            return;
        }
        JsonObject data = new JsonObject();
        data.addProperty("hand", event.getHand() == null ? "null" : event.getHand().name());
        data.add("original", NbtJson.itemStack(event.getOriginal()));
        rec.event("PlayerDestroyItemEvent", data);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos target = CaseRecorder.pos(c.get("pos"));
        AABB box = new AABB(target).inflate(4.0);
        clearDrops(box);
        BlockState state = CaseRecorder.block(c.get("block")).defaultBlockState();
        if (c.has("age")) {
            state = state.setValue(CropBlock.AGE, c.get("age").getAsInt());
        }
        level.setBlock(target.below(),
                (state.getBlock() == Blocks.WHEAT ? Blocks.FARMLAND : Blocks.STONE).defaultBlockState(), 3);
        level.setBlock(target.above(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(target, state, 3);
        if (c.has("chestItems") && level.getBlockEntity(target) instanceof ChestBlockEntity chest) {
            for (JsonElement element : c.getAsJsonArray("chestItems")) {
                JsonObject entry = element.getAsJsonObject();
                chest.setItem(entry.get("slot").getAsInt(),
                        new ItemStack(CaseRecorder.item(entry.get("item")), entry.get("count").getAsInt()));
            }
        }

        JsonObject profile = c.getAsJsonObject("player");
        GameProfile gameProfile = new GameProfile(
                UUID.fromString(profile.get("uuid").getAsString()), profile.get("name").getAsString());
        boolean op = c.has("op") && c.get("op").getAsBoolean();
        if (op) {
            server.getPlayerList().op(gameProfile);
        }
        String outcome;
        boolean[] returned = new boolean[1];
        ServerPlayer actor;
        try {
            actor = new ServerPlayer(server, level, gameProfile);
            RecordingPacketListener packets = RecordingPacketListener.attach(server, actor, rec.ctx, false);
            actor.setPos(target.getX() + 0.5, target.getY() + 1.0, target.getZ() + 0.5);
            actor.gameMode.changeGameModeForPlayer(GameType.byName(c.get("gameType").getAsString()));
            actor.setItemInHand(InteractionHand.MAIN_HAND, tool(c.getAsJsonObject("tool")));

            JsonObject breakEvent = c.getAsJsonObject("breakEvent");
            breakAction = breakEvent.get("action").getAsString();
            breakExp = breakEvent.has("exp") ? breakEvent.get("exp").getAsInt() : 0;
            harvestCheck = optionalBoolean(c.get("harvestCheck"));
            JsonObject hooks = c.getAsJsonObject("hooks");
            TestHooks.reset();
            TestHooks.setSink((name, fields) -> rec.event(name, NbtJson.fromMap(fields)));
            TestHooks.onBlockStartBreakCancel = hooks.get("startBreakCancel").getAsBoolean();
            TestHooks.canHarvestOverride = optionalBoolean(hooks.get("canHarvest"));
            TestHooks.onDestroyedByPlayerReturnsFalse = hooks.get("destroyedFalse").getAsBoolean();

            long seed = c.get("levelSeed").getAsLong();
            level.getRandom().setSeed(seed);
            actor.getRandom().setSeed(seed);
            pos = target;
            player = actor;
            packets.setRecordAllPackets(true);
            outcome = CaseRecorder.outcome(() -> returned[0] = actor.gameMode.destroyBlock(target));
            packets.setRecordAllPackets(false);
        } finally {
            pos = null;
            player = null;
            TestHooks.reset();
            if (op) {
                server.getPlayerList().deop(gameProfile);
            }
        }

        JsonObject result = new JsonObject();
        result.addProperty("outcome", outcome);
        result.addProperty("returned", returned[0]);
        result.add("mainHand", NbtJson.itemStack(actor.getMainHandItem()));
        result.addProperty("exhaustion", NbtJson.f(actor.getFoodData().getExhaustionLevel()));
        rec.result("ServerPlayerGameMode.destroyBlock", result);
        rec.blockNbt("after_destroyBlock",
                NbtJson.blockState(target, level.getBlockState(target), level.getBlockEntity(target)));
        recordDrops(box);

        clearDrops(box);
        level.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(target.below(), Blocks.AIR.defaultBlockState(), 3);
        clearDrops(box);
    }

    private static ItemStack tool(JsonObject t) {
        if (CaseRecorder.item(t.get("item")) == net.minecraft.world.item.Items.AIR) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(CaseRecorder.item(t.get("item")));
        if (t.has("damageLeft") && stack.isDamageableItem()) {
            stack.setDamageValue(stack.getMaxDamage() - t.get("damageLeft").getAsInt());
        }
        if (t.has("fortune") && t.get("fortune").getAsInt() > 0) {
            stack.enchant(Enchantments.BLOCK_FORTUNE, t.get("fortune").getAsInt());
        }
        if (t.has("silk") && t.get("silk").getAsBoolean()) {
            stack.enchant(Enchantments.SILK_TOUCH, 1);
        }
        if (t.has("canDestroy")) {
            ListTag list = new ListTag();
            for (JsonElement id : t.getAsJsonArray("canDestroy")) {
                list.add(StringTag.valueOf(id.getAsString()));
            }
            CompoundTag tag = stack.getOrCreateTag();
            tag.put("CanDestroy", list);
        }
        return stack;
    }

    private static Boolean optionalBoolean(JsonElement element) {
        return element == null || element instanceof JsonNull ? null : element.getAsBoolean();
    }

    private void clearDrops(AABB box) {
        for (Entity e : level.getEntities((Entity) null, box,
                entity -> entity instanceof ItemEntity || entity instanceof ExperienceOrb)) {
            e.discard();
        }
    }

    private void recordDrops(AABB box) {
        List<String> items = new ArrayList<>();
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, box)) {
            items.add(NbtJson.itemStack(entity.getItem()).toString());
        }
        items.sort(String::compareTo);
        List<Integer> orbs = new ArrayList<>();
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, box)) {
            CompoundTag saved = new CompoundTag();
            orb.saveWithoutId(saved);
            for (int i = 0; i < Math.max(1, saved.getShort("Count")); i++) {
                orbs.add(orb.getValue());
            }
        }
        orbs.sort(Integer::compareTo);
        JsonArray itemArray = new JsonArray();
        items.forEach(itemArray::add);
        JsonArray orbArray = new JsonArray();
        orbs.forEach(orbArray::add);
        JsonObject drops = new JsonObject();
        drops.add("items", itemArray);
        drops.add("xpOrbValues", orbArray);
        rec.entityNbt("world_drops", drops);
    }
}
