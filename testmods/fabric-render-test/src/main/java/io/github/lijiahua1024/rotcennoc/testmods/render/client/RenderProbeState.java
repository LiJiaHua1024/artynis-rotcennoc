package io.github.lijiahua1024.rotcennoc.testmods.render.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared probe state for Task 20 Fabric-side mixin injection parity tests.
 */
public final class RenderProbeState {
    // c20_use_item (Minecraft#startUseItem)
    public static volatile boolean useEntityProbeActive = false;
    public static volatile boolean useEntityProbeCancel = false;
    public static final List<String> useEntityProbeHits = new ArrayList<>();
    public static final List<String> useEntityApiHits = new ArrayList<>();

    // c20_game_render (GameRenderer#render)
    public static volatile boolean gameRenderProbeActive = false;
    public static final List<String> gameRenderTrace = new ArrayList<>();
    public static int gameRenderBeforeCount = 0;
    public static int gameRenderAfterCount = 0;
    public static boolean gameRenderLocalsNonNull = false;

    // c20_shader (ShaderInstance.<init>, getOrCreate, ShaderInstance$1#applyImport)
    public static volatile boolean shaderProbeActive = false;
    public static int shaderCtorArgHits = 0;
    public static final List<String> shaderStageVarTypes = new ArrayList<>();
    public static final List<String> shaderImportVarHits = new ArrayList<>();

    private RenderProbeState() {
    }

    public static void resetUseItem() {
        useEntityProbeActive = false;
        useEntityProbeCancel = false;
        useEntityProbeHits.clear();
        useEntityApiHits.clear();
    }

    public static void resetGameRender() {
        gameRenderProbeActive = false;
        gameRenderTrace.clear();
        gameRenderBeforeCount = 0;
        gameRenderAfterCount = 0;
        gameRenderLocalsNonNull = false;
    }

    public static void resetShader() {
        shaderProbeActive = false;
        shaderCtorArgHits = 0;
        shaderStageVarTypes.clear();
        shaderImportVarHits.clear();
    }
}
