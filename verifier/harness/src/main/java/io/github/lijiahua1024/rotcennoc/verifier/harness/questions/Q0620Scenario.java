package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;

/**
 * Q0620: {@code net/minecraft/server/packs/metadata/pack/PackMetadataSectionSerializer#m_6322_}
 * (fromJson).
 *
 * <p>Covers {@code PackMetadataSectionSerializer.java.patch#1.1}: parsing per-type pack formats
 * via {@code ForgeHooks.readTypedPackFormats(json)}.
 */
public final class Q0620Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0620";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject json = JsonParser.parseString(
                "{\"description\":\"q0620\",\"pack_format\":15,\"forge:resource_pack_format\":14,\"forge:client_resources_pack_format\":14,\"forge:data_pack_format\":12,\"forge:server_data_pack_format\":12}"
        ).getAsJsonObject();
        PackMetadataSection section = PackMetadataSection.TYPE.fromJson(json);

        JsonObject out = new JsonObject();
        out.addProperty("defaultFormat", section.getPackFormat());
        out.addProperty("clientFormat", section.getPackFormat(PackType.CLIENT_RESOURCES));
        out.addProperty("serverFormat", section.getPackFormat(PackType.SERVER_DATA));
        ctx.recordReturn("PackMetadataSectionSerializer.fromJson", out);
    }
}
