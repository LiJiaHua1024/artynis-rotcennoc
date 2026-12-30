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

    // c20_level_render (LevelRenderer#renderLevel)
    public static volatile boolean levelRenderProbeActive = false;
    public static int levelBlockEntitiesAnchorHits = 0;
    public static int levelParticleAnchorHits = 0;
    public static int levelChunkDebugAnchorHits = 0;
    public static final List<String> levelApiEvents = new ArrayList<>();

    // c20_liquid (LiquidBlockRenderer#tesselate)
    public static volatile Thread liquidProbeThread = null;
    public static int liquidSameFluidAnchorHits = 0;
    public static int liquidTintConstAnchorHits = 0;

    // c20_rebuild (ChunkRenderDispatcher$RenderChunk$RebuildTask#compile)
    public static volatile Thread rebuildProbeThread = null;
    public static int rebuildBetweenClosedHits = 0;
    public static boolean rebuildLocalsNonNull = false;
    public static int rebuildClearCacheHits = 0;
    public static int rebuildIndigoEmitHits = 0;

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

    public static void resetLevelRender() {
        levelRenderProbeActive = false;
        levelBlockEntitiesAnchorHits = 0;
        levelParticleAnchorHits = 0;
        levelChunkDebugAnchorHits = 0;
        levelApiEvents.clear();
    }

    public static void resetLiquid() {
        liquidProbeThread = null;
        liquidSameFluidAnchorHits = 0;
        liquidTintConstAnchorHits = 0;
    }

    public static void resetRebuild() {
        rebuildProbeThread = null;
        rebuildBetweenClosedHits = 0;
        rebuildLocalsNonNull = false;
        rebuildClearCacheHits = 0;
        rebuildIndigoEmitHits = 0;
    }
}
