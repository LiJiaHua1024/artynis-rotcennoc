package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;

import java.util.Map;

/**
 * Q0619: {@code net/minecraft/server/packs/metadata/pack/PackMetadataSectionSerializer#m_245162_} (toJson).
 *
 * <p>Covers {@code patches/net/minecraft/server/packs/metadata/pack/PackMetadataSectionSerializer.java.patch#2.1}:
 * calling {@code ForgeHooks.writeTypedPackFormats(json, section)}.
 */
public final class Q0619Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0619";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PackMetadataSection section = new PackMetadataSection(
                Component.literal("q0619"),
                15,
                Map.of(PackType.SERVER_DATA, 12, PackType.CLIENT_RESOURCES, 14)
        );
        JsonObject serialized = PackMetadataSection.TYPE.toJson(section);

        JsonObject out = new JsonObject();
        out.addProperty("packFormat", serialized.get("pack_format").getAsInt());
        out.addProperty("hasDataFormat", serialized.has("forge:server_data_pack_format"));
        if (serialized.has("forge:server_data_pack_format")) {
            out.addProperty("dataFormat", serialized.get("forge:server_data_pack_format").getAsInt());
        }
        out.addProperty("hasResourceFormat", serialized.has("forge:resource_pack_format"));
        if (serialized.has("forge:resource_pack_format")) {
            out.addProperty("resourceFormat", serialized.get("forge:resource_pack_format").getAsInt());
        }
        ctx.recordReturn("PackMetadataSectionSerializer.toJson", out);
    }
}
