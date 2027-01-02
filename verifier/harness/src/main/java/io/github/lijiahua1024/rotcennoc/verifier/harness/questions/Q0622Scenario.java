package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraftforge.resource.DelegatingPackResources;

import java.util.List;
import java.util.Map;

/**
 * Question Q0622:
 * {@code net/minecraft/server/packs/repository/Pack#m_246334_} (readPackInfo).
 *
 * <p>Covers {@code patches/net/minecraft/server/packs/repository/Pack.java.patch#3.1}:
 * constructing {@link Pack.Info} with separate {@code SERVER_DATA} / {@code CLIENT_RESOURCES}
 * formats from {@link PackMetadataSection#getPackFormat(PackType)} and {@code packresources.isHidden()}.
 */
public final class Q0622Scenario implements QuestionScenario {
    private static final class HiddenDelegatingPack extends DelegatingPackResources {
        HiddenDelegatingPack(String packId, PackMetadataSection packMeta) {
            super(packId, false, packMeta, List.of());
        }

        @Override
        public boolean isHidden() {
            return true;
        }
    }

    @Override
    public String questionId() {
        return "Q0622";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Split dataFormat (15) vs resourceFormat (12) vs fallback pack_format (10), with isHidden() = true.
        PackMetadataSection splitMeta = new PackMetadataSection(
                Component.literal("q0622_split_hidden"),
                10,
                Map.of(PackType.SERVER_DATA, 15, PackType.CLIENT_RESOURCES, 12));
        Pack.Info splitInfo = Pack.readPackInfo("q0622_hidden",
                id -> new HiddenDelegatingPack(id, splitMeta));
        recordInfo(ctx, "split_formats_hidden", splitInfo);

        // Case 2: Fallback single format (15), with isHidden() = false.
        PackMetadataSection defaultMeta = new PackMetadataSection(
                Component.literal("q0622_default_visible"),
                15);
        Pack.Info defaultInfo = Pack.readPackInfo("q0622_visible",
                id -> new DelegatingPackResources(id, false, defaultMeta, List.of()));
        recordInfo(ctx, "default_format_visible", defaultInfo);
    }

    private static void recordInfo(ScenarioContext ctx, String caseName, Pack.Info info) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        if (info == null) {
            out.add("info", JsonNull.INSTANCE);
        } else {
            out.addProperty("description", info.description().getString());
            out.addProperty("dataFormat", info.dataFormat());
            out.addProperty("resourceFormat", info.resourceFormat());
            out.addProperty("hidden", info.hidden());
            out.addProperty("serverFormat", info.getFormat(PackType.SERVER_DATA));
            out.addProperty("clientFormat", info.getFormat(PackType.CLIENT_RESOURCES));
            out.addProperty("serverCompat", info.compatibility(PackType.SERVER_DATA).name());
            out.addProperty("clientCompat", info.compatibility(PackType.CLIENT_RESOURCES).name());
        }
        ctx.recordReturn("Pack.readPackInfo", out);
    }
}
