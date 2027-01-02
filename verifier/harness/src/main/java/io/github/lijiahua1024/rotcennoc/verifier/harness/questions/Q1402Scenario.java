package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParam;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSet;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

import java.util.Set;
import java.util.TreeSet;

/**
 * Question Q1402:
 * {@code net/minecraft/world/level/storage/loot/parameters/LootContextParamSets#<clinit>()V}.
 *
 * <p>Covers both Forge additions:
 * <ul>
 *   <li>#1.1: {@code CHEST} allows optional {@code LootContextParams.KILLER_ENTITY}</li>
 *   <li>#2.1: {@code FISHING} allows optional {@code LootContextParams.KILLER_ENTITY} and {@code THIS_ENTITY}</li>
 * </ul>
 */
public final class Q1402Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1402";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1402Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Vec3 origin = Vec3.atCenterOf(QuestionArena.ORIGIN);

        recordParamSet(ctx, "chest", LootContextParamSets.CHEST,
                new LootParams.Builder(level)
                        .withParameter(LootContextParams.ORIGIN, origin)
                        .withOptionalParameter(LootContextParams.THIS_ENTITY, player)
                        .withOptionalParameter(LootContextParams.KILLER_ENTITY, player));

        recordParamSet(ctx, "fishing", LootContextParamSets.FISHING,
                new LootParams.Builder(level)
                        .withParameter(LootContextParams.ORIGIN, origin)
                        .withParameter(LootContextParams.TOOL, new ItemStack(Items.FISHING_ROD))
                        .withOptionalParameter(LootContextParams.THIS_ENTITY, player)
                        .withOptionalParameter(LootContextParams.KILLER_ENTITY, player));
    }

    private static void recordParamSet(ScenarioContext ctx, String name, LootContextParamSet set,
                                       LootParams.Builder builder) {
        JsonObject out = new JsonObject();
        out.addProperty("set", name);
        out.addProperty("allowsKillerEntity", set.isAllowed(LootContextParams.KILLER_ENTITY));
        out.addProperty("allowsThisEntity", set.isAllowed(LootContextParams.THIS_ENTITY));
        out.add("required", sortedParamNames(set.getRequired()));
        out.add("allowed", sortedParamNames(set.getAllowed()));
        try {
            LootParams built = builder.create(set);
            out.addProperty("buildWithKillerSucceeded", built != null);
        } catch (IllegalArgumentException ex) {
            out.addProperty("buildWithKillerSucceeded", false);
            out.addProperty("errorClass", ex.getClass().getName());
        }
        ctx.recordReturn("LootContextParamSets." + name, out);
    }

    private static JsonArray sortedParamNames(Set<LootContextParam<?>> params) {
        TreeSet<String> names = new TreeSet<>();
        for (LootContextParam<?> p : params) {
            names.add(p.getName().toString());
        }
        JsonArray arr = new JsonArray();
        for (String n : names) {
            arr.add(n);
        }
        return arr;
    }
}
