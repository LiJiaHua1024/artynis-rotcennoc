package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.common.ForgeMod;

import java.util.Map;
import java.util.TreeMap;

/**
 * Q0726: {@code net/minecraft/world/entity/LivingEntity#m_21183_} (createLivingAttributes).
 *
 * <p>Covers {@code LivingEntity.java.patch#3.1}: adding Forge's SWIM_SPEED, NAMETAG_DISTANCE,
 * ENTITY_GRAVITY, and STEP_HEIGHT_ADDITION attributes to the living attribute supplier builder.
 */
public final class Q0726Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0726";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        AttributeSupplier supplier = LivingEntity.createLivingAttributes().build();

        Map<String, Attribute> probes = new TreeMap<>();
        putProbe(probes, Attributes.MAX_HEALTH);
        putProbe(probes, Attributes.KNOCKBACK_RESISTANCE);
        putProbe(probes, Attributes.MOVEMENT_SPEED);
        putProbe(probes, Attributes.ARMOR);
        putProbe(probes, Attributes.ARMOR_TOUGHNESS);
        putProbe(probes, ForgeMod.SWIM_SPEED.get());
        putProbe(probes, ForgeMod.NAMETAG_DISTANCE.get());
        putProbe(probes, ForgeMod.ENTITY_GRAVITY.get());
        putProbe(probes, ForgeMod.STEP_HEIGHT_ADDITION.get());

        JsonArray entries = new JsonArray();
        for (Map.Entry<String, Attribute> entry : probes.entrySet()) {
            Attribute attr = entry.getValue();
            boolean present = supplier.hasAttribute(attr);
            JsonObject item = new JsonObject();
            item.addProperty("attribute", entry.getKey());
            item.addProperty("present", present);
            if (present) {
                item.addProperty("baseValue", NbtJson.d(supplier.getBaseValue(attr)));
            }
            entries.add(item);
        }

        JsonObject out = new JsonObject();
        out.add("attributes", entries);
        ctx.recordReturn("LivingEntity.createLivingAttributes", out);
    }

    private static void putProbe(Map<String, Attribute> map, Attribute attr) {
        ResourceLocation key = BuiltInRegistries.ATTRIBUTE.getKey(attr);
        if (key != null) {
            map.put(key.toString(), attr);
        }
    }
}
