package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q0997: {@code net/minecraft/world/inventory/EnchantmentMenu#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/EnchantmentMenu.java.patch#1.1}:
 * slot 1 accepts items in {@link Tags.Items#ENCHANTING_FUELS} instead of only {@link Items#LAPIS_LAZULI}.
 */
public final class Q0997Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0997";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MappedRegistry<Item> itemReg = (MappedRegistry<Item>) BuiltInRegistries.ITEM;
        Map<TagKey<Item>, List<Holder<Item>>> originalTags = snapshotTags(itemReg);
        Map<TagKey<Item>, List<Holder<Item>>> updatedTags = new LinkedHashMap<>();
        for (Map.Entry<TagKey<Item>, List<Holder<Item>>> entry : originalTags.entrySet()) {
            updatedTags.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        List<Holder<Item>> fuelTag = updatedTags.computeIfAbsent(
                Tags.Items.ENCHANTING_FUELS, k -> new ArrayList<>());
        Holder<Item> shardHolder = Items.AMETHYST_SHARD.builtInRegistryHolder();
        if (!fuelTag.contains(shardHolder)) {
            fuelTag.add(shardHolder);
        }
        originalTags.putIfAbsent(Tags.Items.ENCHANTING_FUELS, List.of());

        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0997Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            itemReg.bindTags(updatedTags);
            EnchantmentMenu menu = new EnchantmentMenu(1, player.getInventory(), ContainerLevelAccess.NULL);
            record(ctx, "tagged_amethyst", menu.slots.get(1).mayPlace(new ItemStack(Items.AMETHYST_SHARD)));
            record(ctx, "lapis", menu.slots.get(1).mayPlace(new ItemStack(Items.LAPIS_LAZULI)));
            record(ctx, "untagged_dirt", menu.slots.get(1).mayPlace(new ItemStack(Items.DIRT)));
        } finally {
            itemReg.bindTags(originalTags);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean allowed) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mayPlace", allowed);
        ctx.recordReturn("EnchantmentMenu.slot1.mayPlace", out);
    }

    private static Map<TagKey<Item>, List<Holder<Item>>> snapshotTags(MappedRegistry<Item> registry) {
        Map<TagKey<Item>, List<Holder<Item>>> snapshot = new LinkedHashMap<>();
        registry.getTags().forEach(pair -> {
            List<Holder<Item>> list = new ArrayList<>();
            pair.getSecond().forEach(list::add);
            snapshot.put(pair.getFirst(), list);
        });
        return snapshot;
    }
}
