package io.github.lijiahua1024.rotcennoc.testmods.looting;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.functions.LootingEnchantFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceWithLootingCondition;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 looting conflict group.
 * Its mixins mimic puzzles-lib's @ModifyVariable(method="run"/"test", at=@At("STORE"), ordinal=0)
 * handlers on LootingEnchantFunction and LootItemRandomChanceWithLootingCondition by adding +2
 * to the stored looting level. Removing either handler must change the recorded probe results.
 */
public final class FabricLootingTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_looting";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            Sheep target = EntityType.SHEEP.create(level);
            Sheep killer = EntityType.SHEEP.create(level);
            if (target == null || killer == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            target.setPos(1400.5, 100.0, 1400.5);
            killer.setPos(1401.5, 100.0, 1400.5);
            target.setNoAi(true);
            killer.setNoAi(true);
            DamageSource source = level.damageSources().mobAttack(killer);

            LootParams withKillerParams = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, target)
                    .withParameter(LootContextParams.ORIGIN, target.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, source)
                    .withOptionalParameter(LootContextParams.KILLER_ENTITY, killer)
                    .create(LootContextParamSets.ENTITY);
            LootContext withKiller = new LootContext.Builder(withKillerParams)
                    .withOptionalRandomSeed(20261226L).create(null);
            LootParams noKillerParams = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, target)
                    .withParameter(LootContextParams.ORIGIN, target.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, source)
                    .create(LootContextParamSets.ENTITY);
            LootContext noKiller = new LootContext.Builder(noKillerParams)
                    .withOptionalRandomSeed(20261226L).create(null);

            LootItemFunction lootingFn = LootingEnchantFunction
                    .lootingMultiplier(ConstantValue.exactly(1.0F)).setLimit(10).build();
            LootItemCondition chanceCondition = LootItemRandomChanceWithLootingCondition
                    .randomChanceAndLootingBoost(0.0F, 1.0F).build();

            int runWithKiller = lootingFn.apply(new ItemStack(Items.DIAMOND), withKiller).getCount();
            int runNoKiller = lootingFn.apply(new ItemStack(Items.DIAMOND), noKiller).getCount();
            boolean chanceWithKiller = chanceCondition.test(withKiller);
            boolean chanceNoKiller = chanceCondition.test(noKiller);

            root.addProperty("run_with_killer", runWithKiller);
            root.addProperty("run_no_killer", runNoKiller);
            root.addProperty("chance_with_killer", chanceWithKiller);
            root.addProperty("chance_no_killer", chanceNoKiller);
            // The STORE handler applies to every store of the looting-level local, so the
            // living-killer branch store is also modified (+2 -> threshold 2.0 -> true).
            root.addProperty("ok", runWithKiller == 3 && runNoKiller == 1
                    && chanceWithKiller && chanceNoKiller);
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[LOOTING-FABRIC] Wrote report -> {}", outPath);
        } catch (Throwable t) {
            LOGGER.error("[LOOTING-FABRIC] Failed executing Fabric looting test", t);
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
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }
}
