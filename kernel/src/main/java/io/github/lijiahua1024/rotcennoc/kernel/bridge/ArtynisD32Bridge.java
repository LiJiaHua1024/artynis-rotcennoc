package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.fabricmc.fabric.api.resource.ModResourcePack;
import net.fabricmc.fabric.impl.resource.loader.BuiltinModResourcePackSource;
import net.fabricmc.fabric.impl.resource.loader.FabricModResourcePack;
import net.fabricmc.fabric.impl.resource.loader.GroupResourcePack;
import net.fabricmc.fabric.impl.resource.loader.ModResourcePackCreator;
import net.fabricmc.fabric.impl.resource.loader.ResourcePackSourceTracker;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.repository.PackSource;
import com.google.common.base.Joiner;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.item.crafting.Ingredient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Runtime D32 pack-origin classifier and Forge bridge:
 * Ensures Fabric mod data and resource packs are parsed with pure Fabric/vanilla semantics
 * (ignoring Forge-only fields such as {@code conditions} and {@code loader}, and allowing Fabric
 * custom ingredients), while vanilla packs, user datapacks/resourcepacks, and Forge mod packs
 * retain full Forge semantics. Strictly pack-origin based with zero third-party mod IDs or names.
 */
public final class ArtynisD32Bridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d32");
    private static final Joiner SLASH_JOINER = Joiner.on('/');
    private static volatile Field groupNamespacedPacksField;
    private static volatile MethodHandle forgeGetIngredientHandle;
    private static volatile MethodHandle forgeShouldRegisterEntryHandle;
    private static volatile Method forgeDelegatingGetChildrenMethod;
    private static volatile Method forgePathPackResolveMethod;

    private static final ThreadLocal<Integer> FABRIC_DATA_SCOPE_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> CURRENT_REGISTRY_ENTRY_FABRIC = new ThreadLocal<>();

    private ArtynisD32Bridge() {}

    /**
     * Marker {@link BufferedReader} wrapper carrying Fabric-mod pack origin across async worker
     * threads (e.g. {@code ModelManager.loadBlockModels} -> {@code BlockModel.fromStream} and
     * {@code RegistryDataLoader.loadRegistryContents}).
     */
    public static final class FabricOriginBufferedReader extends BufferedReader {
        public FabricOriginBufferedReader(BufferedReader delegate) {
            super(delegate);
        }
    }

    /**
     * Single pack-origin decision entry point (also used for D32 revert verification):
     * returns {@code true} iff {@code pack} (unwrapped to the winning child pack when it is a
     * Fabric {@link GroupResourcePack} such as {@code FabricWrappedVanillaResourcePack}) belongs
     * to a Fabric mod pack rather than vanilla, a user datapack/resourcepack, or Forge/a Forge mod.
     */
    public static boolean isFabricModPack(PackResources pack, PackType packType, ResourceLocation resourceId) {
        if (!KernelConfig.isEnabled() || pack == null) {
            return false;
        }
        return isFabricModPackInternal(pack, packType, resourceId, 0);
    }

    @SuppressWarnings("unchecked")
    private static boolean isFabricModPackInternal(
            PackResources pack, PackType packType, ResourceLocation resourceId, int depth
    ) {
        if (pack == null || depth > 8) {
            return false;
        }
        if (pack instanceof FabricModResourcePack) {
            return true;
        }
        if (pack instanceof GroupResourcePack groupPack) {
            if (packType != null && resourceId != null) {
                Map<String, List<PackResources>> nsMap = getGroupNamespacedPacks(groupPack);
                if (nsMap != null) {
                    List<PackResources> children = nsMap.get(resourceId.getNamespace());
                    if (children != null) {
                        for (int i = children.size() - 1; i >= 0; i--) {
                            PackResources child = children.get(i);
                            if (child != null && child.getResource(packType, resourceId) != null) {
                                return isFabricModPackInternal(child, packType, resourceId, depth + 1);
                            }
                        }
                    }
                }
            }
            return false;
        }

        if (pack instanceof VanillaPackResources
                || pack instanceof PathPackResources
                || pack instanceof FilePackResources) {
            return false;
        }

        String className = pack.getClass().getName();
        if (className.startsWith("net.minecraft.") || className.startsWith("net.minecraftforge.")) {
            return false;
        }
        if (ArtynisCollisionDispatch.isForgeClass(pack.getClass())) {
            return false;
        }

        if (pack instanceof ModResourcePack) {
            return true;
        }

        PackSource source = ResourcePackSourceTracker.getSource(pack);
        if (source == ModResourcePackCreator.RESOURCE_PACK_SOURCE
                || source instanceof BuiltinModResourcePackSource) {
            return true;
        }
        if (source == PackSource.BUILT_IN
                || source == PackSource.WORLD
                || source == PackSource.SERVER
                || source == PackSource.FEATURE) {
            return false;
        }

        // Remaining third-party custom PackResources not originating from Minecraft, Forge, or a
        // Forge mod CodeSource belong to Fabric mods (e.g. dynamic runtime data/resource packs).
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<PackResources>> getGroupNamespacedPacks(GroupResourcePack groupPack) {
        try {
            Field f = groupNamespacedPacksField;
            if (f == null) {
                f = GroupResourcePack.class.getDeclaredField("namespacedPacks");
                f.setAccessible(true);
                groupNamespacedPacksField = f;
            }
            return (Map<String, List<PackResources>>) f.get(groupPack);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to read GroupResourcePack.namespacedPacks", t);
        }
    }

    public static void stampResource(Resource resource, PackType packType, ResourceLocation resourceId) {
        if (resource instanceof D32ResourceAccess access) {
            access.artynis$stampPackOrigin(packType, resourceId);
        }
    }

    public static boolean isFabricModResource(Resource resource, PackType packType, ResourceLocation resourceId) {
        if (!KernelConfig.isEnabled() || resource == null) {
            return false;
        }
        if (resource instanceof D32ResourceAccess access) {
            access.artynis$stampPackOrigin(packType, resourceId);
            return access.artynis$isFabricModResource();
        }
        return isFabricModPack(resource.source(), packType, resourceId);
    }

    public static boolean isFabricModReader(Reader reader) {
        return KernelConfig.isEnabled() && reader instanceof FabricOriginBufferedReader;
    }

    public static void enterFabricDataScope() {
        FABRIC_DATA_SCOPE_DEPTH.set(FABRIC_DATA_SCOPE_DEPTH.get() + 1);
    }

    public static void exitFabricDataScope() {
        int next = FABRIC_DATA_SCOPE_DEPTH.get() - 1;
        if (next <= 0) {
            FABRIC_DATA_SCOPE_DEPTH.remove();
        } else {
            FABRIC_DATA_SCOPE_DEPTH.set(next);
        }
    }

    public static boolean isInFabricDataScope() {
        return KernelConfig.isEnabled() && FABRIC_DATA_SCOPE_DEPTH.get() > 0;
    }

    /**
     * Returns {@code true} when {@link Ingredient#fromJson(JsonElement, boolean)} should bypass
     * Forge's {@code CraftingHelper.getIngredient} and proceed directly to vanilla / Fabric API's
     * {@code IngredientMixin} (either inside a Fabric mod recipe or when the JSON object explicitly
     * carries Fabric API's {@code "fabric:type"} custom ingredient discriminator).
     */
    public static boolean shouldUseVanillaIngredientParsing(JsonElement json) {
        if (!KernelConfig.isEnabled()) {
            return false;
        }
        if (isInFabricDataScope()) {
            return true;
        }
        return json != null && json.isJsonObject() && json.getAsJsonObject().has("fabric:type");
    }

    public static Ingredient invokeForgeCraftingHelperGetIngredient(JsonElement json, boolean allowEmpty) {
        try {
            MethodHandle mh = forgeGetIngredientHandle;
            if (mh == null) {
                Class<?> cls = Class.forName(
                        "net.minecraftforge.common.crafting.CraftingHelper",
                        true,
                        ArtynisD32Bridge.class.getClassLoader()
                );
                mh = MethodHandles.publicLookup().findStatic(
                        cls,
                        "getIngredient",
                        MethodType.methodType(Ingredient.class, JsonElement.class, boolean.class)
                );
                forgeGetIngredientHandle = mh;
            }
            return (Ingredient) mh.invokeExact(json, allowEmpty);
        } catch (Throwable t) {
            throw ArtynisForgeBootstrap.unwrap(t);
        }
    }

    public static void setCurrentRegistryEntryFabric(boolean isFabric) {
        CURRENT_REGISTRY_ENTRY_FABRIC.set(isFabric);
    }

    public static boolean consumeCurrentRegistryEntryFabric() {
        Boolean v = CURRENT_REGISTRY_ENTRY_FABRIC.get();
        CURRENT_REGISTRY_ENTRY_FABRIC.remove();
        return Boolean.TRUE.equals(v);
    }

    public static void clearCurrentRegistryEntryFabric() {
        CURRENT_REGISTRY_ENTRY_FABRIC.remove();
    }

    public static boolean invokeForgeShouldRegisterEntry(JsonElement json) {
        try {
            MethodHandle mh = forgeShouldRegisterEntryHandle;
            if (mh == null) {
                Class<?> cls = Class.forName(
                        "net.minecraftforge.common.crafting.conditions.ICondition",
                        true,
                        ArtynisD32Bridge.class.getClassLoader()
                );
                mh = MethodHandles.publicLookup().findStatic(
                        cls,
                        "shouldRegisterEntry",
                        MethodType.methodType(boolean.class, JsonElement.class)
                );
                forgeShouldRegisterEntryHandle = mh;
            }
            return (boolean) mh.invokeExact(json);
        } catch (Throwable t) {
            throw ArtynisForgeBootstrap.unwrap(t);
        }
    }

    /**
     * Dispatches {@link PackResources#listResources} while handling empty starting paths ({@code ""})
     * for Forge's {@code DelegatingPackResources} / {@code net.minecraftforge.resource.PathPackResources}.
     * On Fabric, mods may list a namespace root via {@code listResources("", filter)}; Forge's
     * {@code PathPackResources} passes {@code ""} to {@code FileUtil.decomposePath("")} and logs
     * {@code Invalid path : Invalid path ''}.
     */
    public static boolean tryHandleEmptyPathPackListResources(
            PackResources pack,
            PackType type,
            String namespace,
            String path,
            PackResources.ResourceOutput output
    ) {
        return KernelConfig.isEnabled()
                && path != null
                && path.isEmpty()
                && handleEmptyPathForgePackListResources(pack, type, namespace, output);
    }

    public static boolean handleDirectEmptyPathForgePack(
            Object packObj,
            Object typeObj,
            String namespace,
            String path,
            Object outputObj
    ) {
        if (!KernelConfig.isEnabled() || path == null || !path.isEmpty()) {
            return false;
        }
        if (packObj instanceof PackResources pack
                && typeObj instanceof PackType type
                && outputObj instanceof PackResources.ResourceOutput output) {
            return handleEmptyPathForgePackListResources(pack, type, namespace, output);
        }
        return false;
    }

    public static void listPackResources(
            PackResources pack,
            PackType type,
            String namespace,
            String path,
            PackResources.ResourceOutput output
    ) {
        if (tryHandleEmptyPathPackListResources(pack, type, namespace, path, output)) {
            return;
        }
        pack.listResources(type, namespace, path, output);
    }

    private static Class<?> findSuperclassByName(Class<?> cls, String targetName) {
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            if (targetName.equals(cur.getName())) {
                return cur;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static boolean handleEmptyPathForgePackListResources(
            PackResources pack,
            PackType type,
            String namespace,
            PackResources.ResourceOutput output
    ) {
        if (pack == null) {
            return false;
        }
        if (pack instanceof GroupResourcePack groupPack) {
            Map<String, List<PackResources>> nsMap = getGroupNamespacedPacks(groupPack);
            if (nsMap != null) {
                List<PackResources> children = nsMap.get(namespace);
                if (children != null) {
                    for (PackResources child : children) {
                        if (child != null) {
                            listPackResources(child, type, namespace, "", output);
                        }
                    }
                }
            }
            return true;
        }
        Class<?> delegatingCls = findSuperclassByName(
                pack.getClass(), "net.minecraftforge.resource.DelegatingPackResources"
        );
        if (delegatingCls != null) {
            try {
                Method m = forgeDelegatingGetChildrenMethod;
                if (m == null) {
                    m = delegatingCls.getMethod("getChildren");
                    m.setAccessible(true);
                    forgeDelegatingGetChildrenMethod = m;
                }
                Collection<PackResources> children = (Collection<PackResources>) m.invoke(pack);
                if (children != null) {
                    for (PackResources child : children) {
                        if (child != null && child.getNamespaces(type).contains(namespace)) {
                            listPackResources(child, type, namespace, "", output);
                        }
                    }
                }
                return true;
            } catch (InvocationTargetException ite) {
                throw ArtynisForgeBootstrap.unwrap(ite.getCause());
            } catch (Throwable t) {
                throw ArtynisForgeBootstrap.unwrap(t);
            }
        }
        Class<?> pathPackCls = findSuperclassByName(
                pack.getClass(), "net.minecraftforge.resource.PathPackResources"
        );
        if (pathPackCls != null) {
            try {
                Method m = forgePathPackResolveMethod;
                if (m == null) {
                    m = pathPackCls.getDeclaredMethod("resolve", String[].class);
                    m.setAccessible(true);
                    forgePathPackResolveMethod = m;
                }
                Path nsRoot = (Path) m.invoke(pack, (Object) new String[]{type.getDirectory(), namespace});
                if (nsRoot != null && Files.isDirectory(nsRoot)) {
                    listForgeNamespaceRoot(namespace, nsRoot.toAbsolutePath(), output);
                }
                return true;
            } catch (InvocationTargetException ite) {
                throw ArtynisForgeBootstrap.unwrap(ite.getCause());
            } catch (Throwable t) {
                throw ArtynisForgeBootstrap.unwrap(t);
            }
        }
        return false;
    }

    private static void listForgeNamespaceRoot(
            String namespace,
            Path absRoot,
            PackResources.ResourceOutput output
    ) {
        try (Stream<Path> stream = Files.find(absRoot, Integer.MAX_VALUE, (p, attr) -> attr.isRegularFile())) {
            stream.forEach(file -> {
                String rel = SLASH_JOINER.join(absRoot.relativize(file));
                ResourceLocation rl = ResourceLocation.tryBuild(namespace, rel);
                if (rl != null) {
                    output.accept(rl, IoSupplier.create(file));
                } else {
                    LOGGER.debug("Ignoring non-ResourceLocation path {}:{} during empty-path Forge pack scan", namespace, rel);
                }
            });
        } catch (IOException e) {
            LOGGER.error("Failed to list path {}", absRoot, e);
        }
    }
}
