package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.resources.ResourceLocation;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for ShaderInstance.<init>, ShaderInstance#getOrCreate, and
 * ShaderInstance$1#applyImport Forge namespace resolution hooks.
 */
public final class ClientShaderBridge {
    private static volatile MethodHandle getShaderImportLocation;

    private ClientShaderBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client shader bridge invocation failed", t);
    }

    private static boolean hasValidNamespacePrefix(String path) {
        int colon = path.indexOf(':');
        if (colon < 0) {
            return false;
        }
        int slash = path.indexOf('/');
        return slash < 0 || colon < slash;
    }

    /**
     * Idempotent rewrite for ShaderInstance(ResourceProvider, String, VertexFormat):
     * if Fabric's ShaderProgramMixin already rewrote the JSON path to "ns:shaders/core/...",
     * keep it; otherwise parse namespaced shader names the same way Forge's ResourceLocation ctor does.
     */
    public static String rewriteCoreJsonLocation(String currentId, String shaderName) {
        if (currentId == null || shaderName == null || !shaderName.contains(":")) {
            return currentId;
        }
        if (hasValidNamespacePrefix(currentId)) {
            return currentId;
        }
        ResourceLocation loc = new ResourceLocation(shaderName);
        return loc.getNamespace() + ":shaders/core/" + loc.getPath() + ".json";
    }

    /**
     * Idempotent rewrite for ShaderInstance#getOrCreate stage path ("shaders/core/" + name + ext).
     */
    public static String rewriteStagePath(String currentPath, String stageName) {
        if (currentPath == null || stageName == null || !stageName.contains(":")) {
            return currentPath;
        }
        if (hasValidNamespacePrefix(currentPath)) {
            return currentPath;
        }
        ResourceLocation loc = new ResourceLocation(stageName);
        return loc.getNamespace() + ":" + currentPath.replace(stageName, loc.getPath());
    }

    /**
     * Resolves GLSL #moj_import paths via ForgeHooksClient.getShaderImportLocation when a
     * namespace is specified in the import, while preserving Fabric relative imports inside
     * a namespaced shader directory (D31).
     */
    public static String resolveImportLocation(String rawBasePath, boolean isRelative, String rawImport, String currentPath) {
        if (rawImport == null) {
            return currentPath;
        }
        String baseNs = null;
        String plainBase = rawBasePath != null ? rawBasePath : "shaders/core/";
        if (hasValidNamespacePrefix(plainBase)) {
            int colon = plainBase.indexOf(':');
            baseNs = plainBase.substring(0, colon);
            plainBase = plainBase.substring(colon + 1);
        }

        if (rawImport.contains(":")) {
            return callForgeGetShaderImportLocation(plainBase, isRelative, rawImport).toString();
        }
        if (isRelative && baseNs != null && !"minecraft".equals(baseNs)) {
            return currentPath;
        }
        return currentPath;
    }

    private static ResourceLocation callForgeGetShaderImportLocation(String basePath, boolean isRelative, String importPath) {
        try {
            MethodHandle mh = getShaderImportLocation;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "getShaderImportLocation",
                        MethodType.methodType(ResourceLocation.class, String.class, boolean.class, String.class));
                getShaderImportLocation = mh;
            }
            return (ResourceLocation) mh.invokeExact(basePath, isRelative, importPath);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
