package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.brewing.PotionBrewEvent;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** BrewingStandBlockEntity#doBrew (m_155290_) with random recipes, bottle slots, events and remainders. */
final class BrewingBrewCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;
    private JsonObject activeSpec;
    private boolean watching;

    private final Consumer<PotionBrewEvent.Pre> onPre = event -> brewPre(event);
    private final Consumer<PotionBrewEvent.Post> onPost = event -> brewPost(event);

    BrewingBrewCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void open() {
        MinecraftForge.EVENT_BUS.addListener(onPre);
        MinecraftForge.EVENT_BUS.addListener(onPost);
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(onPre);
        MinecraftForge.EVENT_BUS.unregister(onPost);
        watching = false;
        activeSpec = null;
    }

    private void brewPre(PotionBrewEvent.Pre event) {
        if (!watching) {
            return;
        }
        if (activeSpec.get("cancel").getAsBoolean()) {
            event.setCanceled(true);
        }
        JsonObject ev = new JsonObject();
        ev.addProperty("canceled", event.isCanceled());
        ev.add("slot0", NbtJson.itemStack(event.getItem(0)));
        ev.add("slot3", NbtJson.itemStack(event.getItem(3)));
        rec.event("PotionBrewEvent.Pre", ev);
    }

    private void brewPost(PotionBrewEvent.Post event) {
        if (!watching) {
            return;
        }
        JsonObject ev = new JsonObject();
        ev.add("slot0", NbtJson.itemStack(event.getItem(0)));
        ev.add("slot3", NbtJson.itemStack(event.getItem(3)));
        rec.event("PotionBrewEvent.Post", ev);
    }

    @Override
    public void run(JsonObject c) {
        BlockPos pos = CaseRecorder.pos(c.get("pos"));
        AABB box = new AABB(pos).inflate(2.0);
        clearRegionEntities(level, box);
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos, Blocks.BREWING_STAND.defaultBlockState(), 3);
        BrewingStandBlockEntity stand = (BrewingStandBlockEntity) level.getBlockEntity(pos);

        CompoundTag tag = new CompoundTag();
        tag.putShort("BrewTime", (short) c.get("brewTime").getAsInt());
        tag.putByte("Fuel", (byte) c.get("fuel").getAsInt());
        stand.load(tag);
        JsonArray slots = c.getAsJsonArray("slots");
        for (int i = 0; i < 3; i++) {
            stand.setItem(i, bottle(slots.get(i).getAsString()));
        }
        stand.setItem(3, ingredient(c.getAsJsonObject("ingredient")));

        activeSpec = c;
        watching = true;
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(
                () -> BrewingStandBlockEntity.serverTick(level, pos, level.getBlockState(pos), stand)));
        watching = false;
        activeSpec = null;

        for (int i = 0; i < 4; i++) {
            out.add("slot" + i, NbtJson.itemStack(stand.getItem(i)));
        }
        List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, box);
        dropped.sort(Comparator.comparing(e -> BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString()));
        JsonArray drops = new JsonArray();
        for (ItemEntity ie : dropped) {
            drops.add(NbtJson.itemStack(ie.getItem()));
        }
        out.add("dropped", drops);
        rec.result("BrewingStandBlockEntity.doBrew", out);

        clearRegionEntities(level, box);
        stand.clearContent();
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), 3);
    }

    private static ItemStack bottle(String kind) {
        return switch (kind) {
            case "glass" -> new ItemStack(Items.GLASS_BOTTLE);
            case "water" -> potion(Potions.WATER);
            case "awkward" -> potion(Potions.AWKWARD);
            default -> ItemStack.EMPTY;
        };
    }

    private static ItemStack potion(net.minecraft.world.item.alchemy.Potion potion) {
        ItemStack stack = new ItemStack(Items.POTION);
        PotionUtils.setPotion(stack, potion);
        return stack;
    }

    private static ItemStack ingredient(JsonObject s) {
        ItemStack stack = new ItemStack(CaseRecorder.item(s.get("item")), s.get("count").getAsInt());
        if (s.has("remTag")) {
            stack.getOrCreateTag().putString("rem_tag", s.get("remTag").getAsString());
        }
        return stack;
    }

    private static void clearRegionEntities(ServerLevel level, AABB box) {
        for (Entity e : level.getEntities((Entity) null, box, ent -> ent instanceof ItemEntity || ent instanceof ExperienceOrb)) {
            e.discard();
        }
    }
}
