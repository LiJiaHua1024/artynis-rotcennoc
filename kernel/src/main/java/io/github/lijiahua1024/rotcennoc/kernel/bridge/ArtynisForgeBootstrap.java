package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.Util;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.loot.LootDataType;
import net.minecraft.world.level.storage.loot.predicates.LootItemConditionType;
import org.apache.commons.lang3.Validate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Common & dedicated-server bridge methods invoked by hand-written conflict patches in patches/
 * (preserves D15 module boundary: patches/ depends only on :kernel, not on forge-universal).
 */
public final class ArtynisForgeBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-bootstrap");

    private static volatile boolean forgeModLoadingStarted = false;
    private static volatile boolean deferClientRegistryFreeze = false;
    private static volatile boolean forgeFluidTypesPreRegistered = false;
    private static volatile boolean forgeBuiltInsPreRegistered = false;
    private static volatile Class<?> namespacedWrapperClass;
    private static volatile Field namespacedWrapperLockedField;
    private static volatile Method readAdditionalLevelSaveDataMethod;
    private static volatile Method lootDataTypeDeserializeMethod;
    private static final ThreadLocal<ResourceManager> CURRENT_LOOT_RESOURCE_MANAGER = new ThreadLocal<>();

    private static final String[] FORGE_DEFERRED_REGISTRY_FIELDS = {
            "DEFERRED_ENTITY_DATA_SERIALIZERS",
            "DEFERRED_GLOBAL_LOOT_MODIFIER_SERIALIZERS",
            "DEFERRED_BIOME_MODIFIER_SERIALIZERS",
            "DEFERRED_FLUID_TYPES",
            "DEFERRED_STRUCTURE_MODIFIER_SERIALIZERS",
            "DEFERRED_HOLDER_SET_TYPES",
            "DEFERRED_DISPLAY_CONTEXTS"
    };

    private static final String[] FORGE_MOD_DEFERRED_REGISTER_FIELDS = {
            "ATTRIBUTES",
            "COMMAND_ARGUMENT_TYPES",
            "BIOME_MODIFIER_SERIALIZERS",
            "STRUCTURE_MODIFIER_SERIALIZERS",
            "HOLDER_SET_TYPES",
            "VANILLA_FLUID_TYPES"
    };

    private ArtynisForgeBootstrap() {}

    public static boolean shouldDeferClientRegistryFreeze() {
        return deferClientRegistryFreeze;
    }

    public static void setDeferClientRegistryFreeze(boolean defer) {
        deferClientRegistryFreeze = defer;
    }

    /**
     * Called inside Bootstrap.bootStrap() right after Forge GameData.vanillaSnapshot() locks the
     * NamespacedWrapper registries so Fabric mod initializers can register entries into
     * BuiltInRegistries and read Forge's own built-in registries/entries (D27) before Forge mod
     * loading begins.
     */
    public static void unlockRegistriesForFabricInit() {
        if (!KernelConfig.isEnabled() || forgeModLoadingStarted) return;
        ArtynisFmlBootstrap.startBackgroundScan();
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
            markClientModLoaderLoadingEarly();
        }
        int count = setNamespacedWrapperLocked(false);
        preRegisterForgeBuiltInRegistries();
        int unlockedAfter = setNamespacedWrapperLocked(false);
        LOGGER.info("Unlocked {} Forge NamespacedWrapper registries ({} after D27 early registration) for Fabric mod initialization",
                count, unlockedAfter);
    }

    private static void markClientModLoaderLoadingEarly() {
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> cmlCls = Class.forName("net.minecraftforge.client.loading.ClientModLoader", true, cl);
            Field loadingField = cmlCls.getDeclaredField("loading");
            loadingField.setAccessible(true);
            loadingField.setBoolean(null, true);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to set ClientModLoader.loading=true before Fabric client initialization", t);
        }
    }

    /**
     * Re-locks Forge NamespacedWrapper registries right before Forge mod loading runs
     * (GameData.unfreezeData() / RegisterEvent then manages Forge registration normally).
     */
    public static void lockRegistriesForForgeInit() {
        if (!KernelConfig.isEnabled()) return;
        forgeModLoadingStarted = true;
        int count = setNamespacedWrapperLocked(true);
        LOGGER.info("Re-locked {} Forge NamespacedWrapper registries before Forge mod loading", count);
    }

    /**
     * D27 early registration step 1 (called during BuiltInRegistries.createContents right after
     * SoundEvents and Fluids load and right before Blocks.<clinit>):
     * Creates Forge's forge:fluid_type registry and registers ForgeMod's vanilla FluidTypes
     * (minecraft:empty, minecraft:water, minecraft:lava) so IForgeFluid queries during Blocks.<clinit>
     * (e.g. BlockStateBase cache initialization) and Fabric mod init work directly through Forge's
     * real Fluid#getFluidType() with no FluidMixin workaround.
     */
    public static synchronized void preRegisterForgeFluidTypes() {
        if (!KernelConfig.isEnabled() || forgeFluidTypesPreRegistered) {
            return;
        }
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> forgeRegistriesCls = Class.forName("net.minecraftforge.registries.ForgeRegistries", true, cl);
            Field deferredFluidTypesField = forgeRegistriesCls.getDeclaredField("DEFERRED_FLUID_TYPES");
            deferredFluidTypesField.setAccessible(true);
            Object deferredFluidTypes = deferredFluidTypesField.get(null);
            boolean created = createDeferredRegistryEarly(deferredFluidTypes, cl);

            Class<?> forgeModCls = Class.forName("net.minecraftforge.common.ForgeMod", true, cl);
            Field vanillaFluidTypesField = forgeModCls.getDeclaredField("VANILLA_FLUID_TYPES");
            vanillaFluidTypesField.setAccessible(true);
            Object vanillaFluidTypes = vanillaFluidTypesField.get(null);
            int entries = populateDeferredRegisterEarly(vanillaFluidTypes, "forge", cl);

            forgeFluidTypesPreRegistered = true;
            LOGGER.info("D27 pre-registered forge:fluid_type (created={}) with {} vanilla FluidType entries before Blocks.<clinit>",
                    created, entries);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to pre-register Forge vanilla FluidTypes (D27)", t);
        }
    }

    /**
     * D27 early registration step 2 (called right after GameData.vanillaSnapshot() and strictly
     * before Fabric mod initializers run):
     * Creates all remaining Forge built-in custom registries from ForgeRegistries.DEFERRED_* and
     * registers all remaining ForgeMod built-in entries (ATTRIBUTES, COMMAND_ARGUMENT_TYPES,
     * BIOME_MODIFIER_SERIALIZERS, STRUCTURE_MODIFIER_SERIALIZERS, HOLDER_SET_TYPES) while preserving
     * exact Forge registry IDs, RegistryObject identities, and RegisterEvent ordering.
     */
    public static synchronized void preRegisterForgeBuiltInRegistries() {
        if (!KernelConfig.isEnabled() || forgeBuiltInsPreRegistered) {
            return;
        }
        preRegisterForgeFluidTypes();
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> forgeRegistriesCls = Class.forName("net.minecraftforge.registries.ForgeRegistries", true, cl);
            int registriesCreated = 0;
            for (String fieldName : FORGE_DEFERRED_REGISTRY_FIELDS) {
                Field df = forgeRegistriesCls.getDeclaredField(fieldName);
                df.setAccessible(true);
                Object deferred = df.get(null);
                if (createDeferredRegistryEarly(deferred, cl)) {
                    registriesCreated++;
                }
            }

            Class<?> forgeModCls = Class.forName("net.minecraftforge.common.ForgeMod", true, cl);
            int entriesRegistered = 0;
            for (String fieldName : FORGE_MOD_DEFERRED_REGISTER_FIELDS) {
                Field f = forgeModCls.getDeclaredField(fieldName);
                f.setAccessible(true);
                Object deferred = f.get(null);
                entriesRegistered += populateDeferredRegisterEarly(deferred, "forge", cl);
            }

            preRegisterForgeModBuiltInExtras(cl, forgeRegistriesCls);

            forgeBuiltInsPreRegistered = true;
            LOGGER.info("D27 pre-registered {} Forge custom registries and {} ForgeMod built-in entries before Fabric mod init",
                    registriesCreated, entriesRegistered);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to pre-register Forge built-in registries/entries (D27)", t);
        }
    }

    private static boolean createDeferredRegistryEarly(Object deferredRegister, ClassLoader cl) throws Throwable {
        Class<?> drCls = deferredRegister.getClass();
        Field factoryField = drCls.getDeclaredField("registryFactory");
        factoryField.setAccessible(true);
        Supplier<?> factory = (Supplier<?>) factoryField.get(deferredRegister);
        if (factory == null) {
            return false;
        }

        Object builder = factory.get();
        Class<?> builderCls = builder.getClass();
        Method createMethod = builderCls.getDeclaredMethod("create");
        createMethod.setAccessible(true);
        Object forgeReg = createMethod.invoke(builder);

        Method getHasWrapperMethod = builderCls.getDeclaredMethod("getHasWrapper");
        getHasWrapperMethod.setAccessible(true);
        boolean hasWrapper = (boolean) getHasWrapperMethod.invoke(builder);
        if (hasWrapper) {
            Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
            ResourceLocation regName = (ResourceLocation) iForgeRegCls.getMethod("getRegistryName").invoke(forgeReg);
            if (!BuiltInRegistries.REGISTRY.containsKey(regName)) {
                Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
                Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);
                Method registerToRoot = rmCls.getDeclaredMethod("registerToRootRegistry", frCls);
                registerToRoot.setAccessible(true);
                invokeWithMappedRegistryUnfreezeIfNeeded(BuiltInRegistries.REGISTRY, () -> registerToRoot.invoke(null, forgeReg));
            }
        }

        Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
        Method onFill = drCls.getDeclaredMethod("onFill", iForgeRegCls);
        onFill.setAccessible(true);
        onFill.invoke(deferredRegister, forgeReg);

        // Clear registryFactory so ForgeDeferredRegistriesSetup.setup() later will not re-create it
        factoryField.set(deferredRegister, null);
        return true;
    }

    @SuppressWarnings("unchecked")
    private static int populateDeferredRegisterEarly(Object deferredRegister, String ownerModId, ClassLoader cl) throws Throwable {
        Class<?> drCls = deferredRegister.getClass();
        Field seenField = drCls.getDeclaredField("seenRegisterEvent");
        seenField.setAccessible(true);
        if (seenField.getBoolean(deferredRegister)) {
            return 0;
        }
        Field entriesField = drCls.getDeclaredField("entries");
        entriesField.setAccessible(true);
        Map<Object, Supplier<?>> entries = (Map<Object, Supplier<?>>) entriesField.get(deferredRegister);
        if (entries.isEmpty()) {
            seenField.setBoolean(deferredRegister, true);
            return 0;
        }

        Field registryKeyField = drCls.getDeclaredField("registryKey");
        registryKeyField.setAccessible(true);
        ResourceKey<? extends Registry<?>> registryKey = (ResourceKey<? extends Registry<?>>) registryKeyField.get(deferredRegister);

        Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
        Object activeRm = rmCls.getField("ACTIVE").get(null);
        Method getRegByKey = rmCls.getMethod("getRegistry", ResourceKey.class);
        Object forgeReg = getRegByKey.invoke(activeRm, registryKey);

        Class<?> roCls = Class.forName("net.minecraftforge.registries.RegistryObject", true, cl);
        Method roGetId = roCls.getMethod("getId");

        int count = 0;
        if (forgeReg != null) {
            Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);
            Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
            Method isLockedMethod = frCls.getMethod("isLocked");
            Method unfreezeMethod = frCls.getMethod("unfreeze");
            Method freezeMethod = frCls.getMethod("freeze");
            Method addMethod = frCls.getDeclaredMethod("add", int.class, ResourceLocation.class, Object.class, String.class);
            addMethod.setAccessible(true);
            Method updateRefMethod = roCls.getDeclaredMethod("updateReference", iForgeRegCls);
            updateRefMethod.setAccessible(true);

            boolean wasFrozen = (boolean) isLockedMethod.invoke(forgeReg);
            if (wasFrozen) {
                unfreezeMethod.invoke(forgeReg);
            }
            try {
                for (Map.Entry<Object, Supplier<?>> entry : entries.entrySet()) {
                    Object ro = entry.getKey();
                    ResourceLocation id = (ResourceLocation) roGetId.invoke(ro);
                    Object value = entry.getValue().get();
                    addMethod.invoke(forgeReg, -1, id, value, ownerModId);
                    updateRefMethod.invoke(ro, forgeReg);
                    count++;
                }
            } finally {
                if (wasFrozen) {
                    freezeMethod.invoke(forgeReg);
                }
            }
        } else {
            Registry<Object> vanillaReg = (Registry<Object>) BuiltInRegistries.REGISTRY.get(registryKey.location());
            if (vanillaReg == null) {
                throw new IllegalStateException("Target registry not found for early D27 registration: " + registryKey.location());
            }
            Method updateRefVanilla = roCls.getDeclaredMethod("updateReference", Registry.class);
            updateRefVanilla.setAccessible(true);
            for (Map.Entry<Object, Supplier<?>> entry : entries.entrySet()) {
                Object ro = entry.getKey();
                ResourceLocation id = (ResourceLocation) roGetId.invoke(ro);
                Object value = entry.getValue().get();
                invokeWithMappedRegistryUnfreezeIfNeeded(vanillaReg, () -> Registry.register(vanillaReg, id, value));
                updateRefVanilla.invoke(ro, vanillaReg);
                count++;
            }
        }

        seenField.setBoolean(deferredRegister, true);
        return count;
    }

    @SuppressWarnings("unchecked")
    private static void preRegisterForgeModBuiltInExtras(ClassLoader cl, Class<?> forgeRegistriesCls) throws Throwable {
        // 1. CraftingHelper built-in IConditionSerializers and IIngredientSerializers (including minecraft:item)
        Class<?> chCls = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", true, cl);
        Class<?> condSerItf = Class.forName("net.minecraftforge.common.crafting.conditions.IConditionSerializer", true, cl);
        Class<?> ingSerItf = Class.forName("net.minecraftforge.common.crafting.IIngredientSerializer", true, cl);
        Method regCond = chCls.getMethod("register", condSerItf);
        Method regIng = chCls.getMethod("register", ResourceLocation.class, ingSerItf);
        Method getCondId = condSerItf.getMethod("getID");
        Field condMapField = chCls.getDeclaredField("conditions");
        condMapField.setAccessible(true);
        Map<ResourceLocation, ?> condMap = (Map<ResourceLocation, ?>) condMapField.get(null);
        Field ingMapField = chCls.getDeclaredField("ingredients");
        ingMapField.setAccessible(true);
        Map<ResourceLocation, ?> ingMap = (Map<ResourceLocation, ?>) ingMapField.get(null);

        String[] condSerializerClasses = {
                "net.minecraftforge.common.crafting.conditions.AndCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.FalseCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.ItemExistsCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.ModLoadedCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.NotCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.OrCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.TrueCondition$Serializer",
                "net.minecraftforge.common.crafting.conditions.TagEmptyCondition$Serializer"
        };
        for (String clsName : condSerializerClasses) {
            Object inst = Class.forName(clsName, true, cl).getField("INSTANCE").get(null);
            ResourceLocation id = (ResourceLocation) getCondId.invoke(inst);
            if (!condMap.containsKey(id)) {
                regCond.invoke(null, inst);
            }
        }

        Object[][] ingSerializers = {
                {new ResourceLocation("forge", "compound"), "net.minecraftforge.common.crafting.CompoundIngredient$Serializer"},
                {new ResourceLocation("forge", "nbt"), "net.minecraftforge.common.crafting.StrictNBTIngredient$Serializer"},
                {new ResourceLocation("forge", "partial_nbt"), "net.minecraftforge.common.crafting.PartialNBTIngredient$Serializer"},
                {new ResourceLocation("forge", "difference"), "net.minecraftforge.common.crafting.DifferenceIngredient$Serializer"},
                {new ResourceLocation("forge", "intersection"), "net.minecraftforge.common.crafting.IntersectionIngredient$Serializer"},
                {new ResourceLocation("minecraft", "item"), "net.minecraftforge.common.crafting.VanillaIngredientSerializer"}
        };
        for (Object[] pair : ingSerializers) {
            ResourceLocation id = (ResourceLocation) pair[0];
            if (!ingMap.containsKey(id)) {
                Object inst = Class.forName((String) pair[1], true, cl).getField("INSTANCE").get(null);
                regIng.invoke(null, id, inst);
            }
        }

        // 2. forge:conditional RecipeSerializer into ForgeRegistries.RECIPE_SERIALIZERS
        Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);
        Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
        Method isLockedMethod = frCls.getMethod("isLocked");
        Method unfreezeMethod = frCls.getMethod("unfreeze");
        Method freezeMethod = frCls.getMethod("freeze");
        Method addMethod = frCls.getDeclaredMethod("add", int.class, ResourceLocation.class, Object.class, String.class);
        addMethod.setAccessible(true);

        ResourceLocation condRecipeId = new ResourceLocation("forge", "conditional");
        if (!BuiltInRegistries.RECIPE_SERIALIZER.containsKey(condRecipeId)) {
            Class<?> condSerCls = Class.forName("net.minecraftforge.common.crafting.ConditionalRecipe$Serializer", true, cl);
            Object condSerializer = condSerCls.getDeclaredConstructor().newInstance();
            Object recipeSerReg = forgeRegistriesCls.getField("RECIPE_SERIALIZERS").get(null);
            if (frCls.isInstance(recipeSerReg)) {
                boolean wasLocked = (boolean) isLockedMethod.invoke(recipeSerReg);
                if (wasLocked) unfreezeMethod.invoke(recipeSerReg);
                try {
                    addMethod.invoke(recipeSerReg, -1, condRecipeId, condSerializer, "forge");
                } finally {
                    if (wasLocked) freezeMethod.invoke(recipeSerReg);
                }
            } else {
                RecipeSerializer<?> ser = (RecipeSerializer<?>) condSerializer;
                invokeWithMappedRegistryUnfreezeIfNeeded(BuiltInRegistries.RECIPE_SERIALIZER,
                        () -> Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, condRecipeId, ser));
            }
        }

        // 3. Forge built-in LootItemConditionTypes (forge:loot_table_id, forge:can_tool_perform_action)
        ResourceLocation lootTableIdKey = new ResourceLocation("forge", "loot_table_id");
        if (!BuiltInRegistries.LOOT_CONDITION_TYPE.containsKey(lootTableIdKey)) {
            LootItemConditionType lootIdType = (LootItemConditionType) Class.forName(
                    "net.minecraftforge.common.loot.LootTableIdCondition", true, cl
            ).getField("LOOT_TABLE_ID").get(null);
            invokeWithMappedRegistryUnfreezeIfNeeded(BuiltInRegistries.LOOT_CONDITION_TYPE,
                    () -> Registry.register(BuiltInRegistries.LOOT_CONDITION_TYPE, lootTableIdKey, lootIdType));
        }
        ResourceLocation canToolKey = new ResourceLocation("forge", "can_tool_perform_action");
        if (!BuiltInRegistries.LOOT_CONDITION_TYPE.containsKey(canToolKey)) {
            LootItemConditionType canToolType = (LootItemConditionType) Class.forName(
                    "net.minecraftforge.common.loot.CanToolPerformAction", true, cl
            ).getField("LOOT_CONDITION_TYPE").get(null);
            invokeWithMappedRegistryUnfreezeIfNeeded(BuiltInRegistries.LOOT_CONDITION_TYPE,
                    () -> Registry.register(BuiltInRegistries.LOOT_CONDITION_TYPE, canToolKey, canToolType));
        }

        // 4. Vanilla ItemDisplayContexts into ForgeRegistries.DISPLAY_CONTEXTS
        Object dispReg = forgeRegistriesCls.getField("DISPLAY_CONTEXTS").get(null);
        if (dispReg instanceof Supplier<?> dispSupplier) {
            dispReg = dispSupplier.get();
        }
        Class<?> internalRegItf = Class.forName("net.minecraftforge.registries.IForgeRegistryInternal", true, cl);
        Method internalRegister = internalRegItf.getMethod("register", int.class, ResourceLocation.class, Object.class);
        Method containsKey = iForgeRegCls.getMethod("containsKey", ResourceLocation.class);
        Method isModdedMethod = ItemDisplayContext.class.getMethod("isModded");
        boolean dispWasLocked = (boolean) isLockedMethod.invoke(dispReg);
        if (dispWasLocked) unfreezeMethod.invoke(dispReg);
        try {
            for (ItemDisplayContext ctx : ItemDisplayContext.values()) {
                if (!(boolean) isModdedMethod.invoke(ctx)) {
                    ResourceLocation ctxKey = new ResourceLocation("minecraft", ctx.getSerializedName());
                    if (!(boolean) containsKey.invoke(dispReg, ctxKey)) {
                        internalRegister.invoke(dispReg, (int) ctx.getId(), ctxKey, ctx);
                    }
                }
            }
        } finally {
            if (dispWasLocked) freezeMethod.invoke(dispReg);
        }

        // 5. Tags.Items.ENCHANTING_FUELS optional tag default (Items.LAPIS_LAZULI) & ATTRIBUTES legacy aliases
        Object itemsReg = forgeRegistriesCls.getField("ITEMS").get(null);
        Object tagMgr = iForgeRegCls.getMethod("tags").invoke(itemsReg);
        if (tagMgr != null) {
            Object enchantingFuelsTag = Class.forName("net.minecraftforge.common.Tags$Items", true, cl)
                    .getField("ENCHANTING_FUELS").get(null);
            Object lapisHolder = iForgeRegCls.getMethod("getDelegateOrThrow", Object.class)
                    .invoke(itemsReg, Items.LAPIS_LAZULI);
            Class<?> tagMgrItf = Class.forName("net.minecraftforge.registries.tags.ITagManager", true, cl);
            tagMgrItf.getMethod("addOptionalTagDefaults", TagKey.class, Set.class)
                    .invoke(tagMgr, enchantingFuelsTag, Set.of(lapisHolder));
        }

        Object attrReg = forgeRegistriesCls.getField("ATTRIBUTES").get(null);
        Method addAlias = frCls.getMethod("addAlias", ResourceLocation.class, ResourceLocation.class);
        addAlias.invoke(attrReg, new ResourceLocation("forge", "reach_distance"), new ResourceLocation("forge", "block_reach"));
        addAlias.invoke(attrReg, new ResourceLocation("forge", "attack_range"), new ResourceLocation("forge", "entity_reach"));

        // 6. ForgeMod built-in datapack registries (forge:biome_modifier, forge:structure_modifier) + Fabric sync
        Class<?> keysCls = Class.forName("net.minecraftforge.registries.ForgeRegistries$Keys", true, cl);
        ResourceKey<?> biomeModifiersKey = (ResourceKey<?>) keysCls.getField("BIOME_MODIFIERS").get(null);
        ResourceKey<?> structureModifiersKey = (ResourceKey<?>) keysCls.getField("STRUCTURE_MODIFIERS").get(null);
        List<RegistryDataLoader.RegistryData<?>> existingDp =
                (List<RegistryDataLoader.RegistryData<?>>) invokeStatic(
                        "net.minecraftforge.registries.DataPackRegistriesHooks", "getDataPackRegistries"
                );
        Set<ResourceKey<?>> existingDpKeys = new HashSet<>();
        for (RegistryDataLoader.RegistryData<?> rd : existingDp) {
            existingDpKeys.add(rd.key());
        }
        if (!existingDpKeys.contains(biomeModifiersKey) || !existingDpKeys.contains(structureModifiersKey)) {
            Class<?> newRegCls = Class.forName("net.minecraftforge.registries.DataPackRegistryEvent$NewRegistry", true, cl);
            var ctor = newRegCls.getDeclaredConstructor();
            ctor.setAccessible(true);
            Object newRegEvt = ctor.newInstance();
            Method dpRegMethod = newRegCls.getMethod("dataPackRegistry", ResourceKey.class, Codec.class);
            if (!existingDpKeys.contains(biomeModifiersKey)) {
                Object bmCodec = Class.forName("net.minecraftforge.common.world.BiomeModifier", true, cl)
                        .getField("DIRECT_CODEC").get(null);
                dpRegMethod.invoke(newRegEvt, biomeModifiersKey, bmCodec);
            }
            if (!existingDpKeys.contains(structureModifiersKey)) {
                Object smCodec = Class.forName("net.minecraftforge.common.world.StructureModifier", true, cl)
                        .getField("DIRECT_CODEC").get(null);
                dpRegMethod.invoke(newRegEvt, structureModifiersKey, smCodec);
            }
            Method processMethod = newRegCls.getDeclaredMethod("process");
            processMethod.setAccessible(true);
            processMethod.invoke(newRegEvt);
        }
        syncDataPackRegistriesWithFabric();
    }

    /**
     * Posts mod-bus events to the built-in {@code "forge"} container exactly like real Forge, but
     * skips the ForgeMod/DeferredRegister listeners whose registrations were already performed by
     * D27 early registration ({@link #preRegisterForgeBuiltInRegistries()}). Optional milk-fluid
     * registration is preserved by invoking ForgeMod#registerFluids before posting RegisterEvent.
     */
    public static boolean postForgeContainerModBusEvent(Object forgeModInstance, Object eventBus, Object modBusEvent) {
        if (!KernelConfig.isEnabled() || !forgeBuiltInsPreRegistered || eventBus == null || modBusEvent == null) {
            return false;
        }
        String evtClass = modBusEvent.getClass().getName();
        boolean isNewRegistry = "net.minecraftforge.registries.DataPackRegistryEvent$NewRegistry".equals(evtClass);
        boolean isRegister = "net.minecraftforge.registries.RegisterEvent".equals(evtClass);
        if (!isNewRegistry && !isRegister) {
            return false;
        }
        if (isRegister && forgeModInstance != null) {
            try {
                Method regFluids = forgeModInstance.getClass().getMethod("registerFluids", modBusEvent.getClass());
                regFluids.invoke(forgeModInstance, modBusEvent);
            } catch (InvocationTargetException ite) {
                throw unwrap(ite.getCause());
            } catch (Throwable t) {
                throw new RuntimeException("Failed to dispatch ForgeMod#registerFluids during RegisterEvent", t);
            }
        }
        try {
            Set<Object> skipListeners = collectPreRegisteredForgeListeners(eventBus);
            Class<?> dispatcherType = null;
            Method postWithDispatcher = null;
            for (Method m : eventBus.getClass().getMethods()) {
                if (!"post".equals(m.getName()) || m.getParameterCount() != 2) continue;
                Class<?>[] pts = m.getParameterTypes();
                if (pts[1].isInterface()
                        && "net.minecraftforge.eventbus.api.IEventBusInvokeDispatcher".equals(pts[1].getName())) {
                    postWithDispatcher = m;
                    dispatcherType = pts[1];
                    break;
                }
            }
            if (postWithDispatcher == null || dispatcherType == null) {
                throw new IllegalStateException("EventBus.post(Event, IEventBusInvokeDispatcher) not found on "
                        + eventBus.getClass().getName());
            }
            ClassLoader cl = dispatcherType.getClassLoader();
            Class<?> eventBase = Class.forName("net.minecraftforge.eventbus.api.Event", false, cl);
            Class<?> listenerItf = Class.forName("net.minecraftforge.eventbus.api.IEventListener", false, cl);
            Method listenerInvoke = listenerItf.getMethod("invoke", eventBase);
            Object dispatcher = Proxy.newProxyInstance(cl, new Class<?>[]{dispatcherType}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == (args != null && args.length > 0 ? args[0] : null);
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "toString" -> "ArtynisForgeContainerEventDispatcher";
                        default -> null;
                    };
                }
                if ("invoke".equals(method.getName()) && args != null && args.length == 2) {
                    Object listener = args[0];
                    Object event = args[1];
                    if (listener != null && !skipListeners.contains(listener)) {
                        try {
                            listenerInvoke.invoke(listener, event);
                        } catch (InvocationTargetException ite) {
                            throw unwrap(ite.getCause());
                        }
                    }
                    return null;
                }
                throw new UnsupportedOperationException("Unexpected dispatcher method: " + method);
            });
            postWithDispatcher.invoke(eventBus, modBusEvent, dispatcher);
            return true;
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to post " + evtClass + " to forge container mod bus", t);
        }
    }

    private static Set<Object> collectPreRegisteredForgeListeners(Object eventBus) throws Throwable {
        Field f = findDeclaredField(eventBus.getClass(), "listeners");
        if (f == null) {
            throw new IllegalStateException("EventBus.listeners field not found on " + eventBus.getClass().getName());
        }
        f.setAccessible(true);
        Object raw = f.get(eventBus);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalStateException("EventBus.listeners is not a Map on " + eventBus.getClass().getName());
        }
        Set<Object> skip = new HashSet<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            Object target = e.getKey();
            if (target == null) continue;
            String cn = target.getClass().getName();
            boolean duplicateSource = cn.startsWith("net.minecraftforge.common.ForgeMod$$Lambda")
                    || "net.minecraftforge.registries.DeferredRegister$EventDispatcher".equals(cn);
            if (duplicateSource && e.getValue() instanceof Iterable<?> listeners) {
                for (Object l : listeners) {
                    if (l != null) skip.add(l);
                }
            }
        }
        return skip;
    }

    private static Field findDeclaredField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException nsfe) {
                LOGGER.debug("Field {} not declared on {}, checking superclass", name, c.getName());
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Throwable;
    }

    private static void invokeWithMappedRegistryUnfreezeIfNeeded(Registry<?> registry, ThrowingRunnable action) throws Throwable {
        try {
            action.run();
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof IllegalStateException && registry instanceof MappedRegistry<?> mapped) {
                unfreezeRunAndRefreeze(mapped, action);
            } else {
                throw cause != null ? cause : ite;
            }
        } catch (IllegalStateException ise) {
            if (registry instanceof MappedRegistry<?> mapped) {
                unfreezeRunAndRefreeze(mapped, action);
            } else {
                throw ise;
            }
        }
    }

    private static void unfreezeRunAndRefreeze(MappedRegistry<?> mapped, ThrowingRunnable action) throws Throwable {
        Method unfreeze = MappedRegistry.class.getMethod("unfreeze");
        unfreeze.invoke(mapped);
        try {
            action.run();
        } finally {
            mapped.freeze();
        }
    }

    private static int setNamespacedWrapperLocked(boolean locked) {
        try {
            Class<?> wrapperClass = namespacedWrapperClass;
            Field lockedField = namespacedWrapperLockedField;
            if (wrapperClass == null || lockedField == null) {
                ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
                wrapperClass = Class.forName("net.minecraftforge.registries.NamespacedWrapper", false, cl);
                lockedField = wrapperClass.getDeclaredField("locked");
                lockedField.setAccessible(true);
                namespacedWrapperClass = wrapperClass;
                namespacedWrapperLockedField = lockedField;
            }
            int updated = 0;
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                if (wrapperClass.isInstance(registry)) {
                    lockedField.setBoolean(registry, locked);
                    updated++;
                }
            }
            return updated;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to set NamespacedWrapper.locked=" + locked, t);
        }
    }

    /**
     * Invoked from MainMixin right after Util.startTimerHackThread() (strictly after Fabric's Hooks.startServer).
     */
    public static void loadServerMods(String[] args) {
        if (!KernelConfig.isEnabled()) return;
        if (args != null) {
            for (String arg : args) {
                if ("--initSettings".equals(arg)) {
                    LOGGER.info("Skipping Forge ServerModLoader.load() due to --initSettings");
                    return;
                }
            }
        }
        lockRegistriesForForgeInit();
        LOGGER.info("Starting Forge ServerModLoader.load()");
        invokeStatic("net.minecraftforge.server.loading.ServerModLoader", "load");
        LOGGER.info("Completed Forge ServerModLoader.load()");
        syncDataPackRegistriesWithFabric();
    }

    /**
     * Bridges Forge's DataPackRegistriesHooks (e.g. forge:biome_modifier, forge:structure_modifier,
     * and any mod DataPackRegistryEvent.NewRegistry entries) into Fabric API's DynamicRegistries so
     * Fabric's SaveLoadingMixin (which overrides WorldLoader.load's registry list with
     * DynamicRegistries.getDynamicRegistries()) loads all vanilla + Fabric + Forge datapack registries.
     */
    @SuppressWarnings("unchecked")
    public static synchronized void syncDataPackRegistriesWithFabric() {
        if (!KernelConfig.isEnabled()) return;
        try {
            List<RegistryDataLoader.RegistryData<?>> forgeEntries =
                    (List<RegistryDataLoader.RegistryData<?>>) invokeStatic(
                            "net.minecraftforge.registries.DataPackRegistriesHooks",
                            "getDataPackRegistries"
                    );
            Set<ResourceKey<? extends Registry<?>>> syncedCustom =
                    (Set<ResourceKey<? extends Registry<?>>>) invokeStatic(
                            "net.minecraftforge.registries.DataPackRegistriesHooks",
                            "getSyncedCustomRegistries"
                    );
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> hooksClass = Class.forName("net.minecraftforge.registries.DataPackRegistriesHooks", true, cl);
            Field netField = hooksClass.getDeclaredField("NETWORKABLE_REGISTRIES");
            netField.setAccessible(true);
            Map<ResourceKey<? extends Registry<?>>, Object> forgeNetMap =
                    (Map<ResourceKey<? extends Registry<?>>, Object>) netField.get(null);

            Set<ResourceKey<? extends Registry<?>>> existingFabricKeys = new HashSet<>();
            for (RegistryDataLoader.RegistryData<?> entry : DynamicRegistries.getDynamicRegistries()) {
                existingFabricKeys.add(entry.key());
            }

            List<String> syncedNames = new ArrayList<>();
            for (RegistryDataLoader.RegistryData<?> entry : forgeEntries) {
                if (existingFabricKeys.add(entry.key())) {
                    registerDynamicRegistryEntry(entry, syncedCustom.contains(entry.key()), forgeNetMap);
                    syncedNames.add(entry.key().location().toString());
                }
            }
            LOGGER.info("Synced {} Forge datapack registries into Fabric DynamicRegistries: {}",
                    syncedNames.size(), syncedNames);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to sync Forge datapack registries into Fabric DynamicRegistries", t);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void registerDynamicRegistryEntry(
            RegistryDataLoader.RegistryData<T> entry,
            boolean isSynced,
            Map<ResourceKey<? extends Registry<?>>, Object> forgeNetMap
    ) throws ReflectiveOperationException {
        if (isSynced) {
            Object netData = forgeNetMap.get(entry.key());
            Codec<T> netCodec = entry.elementCodec();
            if (netData != null) {
                for (var rc : netData.getClass().getRecordComponents()) {
                    if (Codec.class.isAssignableFrom(rc.getType())) {
                        Method acc = rc.getAccessor();
                        acc.setAccessible(true);
                        Object val = acc.invoke(netData);
                        if (val instanceof Codec<?>) {
                            netCodec = (Codec<T>) val;
                            break;
                        }
                    }
                }
            }
            DynamicRegistries.registerSynced(entry.key(), entry.elementCodec(), netCodec);
        } else {
            DynamicRegistries.register(entry.key(), entry.elementCodec());
        }
    }

    /**
     * Validates BuiltInRegistries after both Fabric and Forge mod loading finish.
     * On real Forge, BuiltInRegistries.validate runs during Bootstrap before custom Forge registries
     * (such as forge:entity_data_serializers and forge:global_loot_modifier_serializers, which are
     * legitimately empty when no mods add entries) are registered into BuiltInRegistries.REGISTRY.
     * Fabric API defers validate() until after mod loading; this keeps strict validation for all
     * vanilla registries and all DefaultedRegistry default entries while allowing legitimately empty
     * non-vanilla Forge-managed registries present in RegistryManager.ACTIVE.
     */
    public static <T extends Registry<?>> boolean validateBuiltInRegistries(Registry<T> root) {
        if (!KernelConfig.isEnabled()) return false;
        root.forEach(reg -> {
            ResourceLocation key = root.getKey(reg);
            if (reg.keySet().isEmpty() && !isCustomForgeRegistry(key)) {
                Util.logAndPauseIfInIde("Registry '" + key + "' was empty after loading");
            }
            if (reg instanceof DefaultedRegistry<?> defReg) {
                ResourceLocation defKey = defReg.getDefaultKey();
                Validate.notNull(
                        defReg.get(defKey),
                        "Missing default of DefaultedMappedRegistry: " + key + ", Entry: " + defKey
                );
            }
        });
        return true;
    }

    private static boolean isCustomForgeRegistry(ResourceLocation key) {
        if (key == null || "minecraft".equals(key.getNamespace())) {
            return false;
        }
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> rmClass = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
            Object active = rmClass.getField("ACTIVE").get(null);
            Method getReg = rmClass.getMethod("getRegistry", ResourceLocation.class);
            return getReg.invoke(active, key) != null;
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to query Forge RegistryManager.ACTIVE for " + key, cause);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to query Forge RegistryManager.ACTIVE for " + key, t);
        }
    }

    /**
     * Invoked from MainMixin right after LevelStorageSource.validateAndCreateAccess() creates LevelStorageAccess.
     */
    public static LevelStorageSource.LevelStorageAccess readAdditionalLevelSaveData(
            LevelStorageSource.LevelStorageAccess access
    ) {
        if (!KernelConfig.isEnabled() || access == null) {
            return access;
        }
        try {
            Method m = readAdditionalLevelSaveDataMethod;
            if (m == null) {
                m = LevelStorageSource.LevelStorageAccess.class.getMethod("readAdditionalLevelSaveData");
                readAdditionalLevelSaveDataMethod = m;
            }
            m.invoke(access);
            return access;
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke LevelStorageAccess.readAdditionalLevelSaveData()", t);
        }
    }

    /**
     * Binds the active {@link ResourceManager} for the current async loot-table worker thread so
     * vanilla {@code LootDataManager#method_51189} (which runs Fabric API's
     * {@code fabric:load_conditions} check in {@code method_51195}) forwards the real
     * {@link ResourceManager} to Forge's 3-arg {@code LootDataType#deserialize}.
     */
    public static void runWithLootResourceManager(ResourceManager resourceManager, Runnable action) {
        ResourceManager prev = CURRENT_LOOT_RESOURCE_MANAGER.get();
        CURRENT_LOOT_RESOURCE_MANAGER.set(resourceManager);
        try {
            action.run();
        } finally {
            if (prev != null) {
                CURRENT_LOOT_RESOURCE_MANAGER.set(prev);
            } else {
                CURRENT_LOOT_RESOURCE_MANAGER.remove();
            }
        }
    }

    /**
     * Backward-compatible vanilla 2-arg LootDataType.deserialize(ResourceLocation, JsonElement) bridge
     * delegating to Forge's 3-arg deserialize(ResourceLocation, JsonElement, ResourceManager).
     */
    public static Optional<?> deserializeLootDataType(
            LootDataType<?> lootDataType, ResourceLocation id, JsonElement json
    ) {
        try {
            Method m = lootDataTypeDeserializeMethod;
            if (m == null) {
                m = LootDataType.class.getMethod("deserialize", ResourceLocation.class, JsonElement.class, ResourceManager.class);
                lootDataTypeDeserializeMethod = m;
            }
            return (Optional<?>) m.invoke(lootDataType, id, json, CURRENT_LOOT_RESOURCE_MANAGER.get());
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke LootDataType.deserialize(ResourceLocation, JsonElement, ResourceManager)", t);
        }
    }

    static Object invokeStatic(String className, String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> cls = Class.forName(className, true, cl);
            Method m = cls.getMethod(methodName, paramTypes);
            return m.invoke(null, args);
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke " + className + "#" + methodName, t);
        }
    }

    static Object invokeStatic(String className, String methodName) {
        return invokeStatic(className, methodName, new Class<?>[0]);
    }

    static RuntimeException unwrap(Throwable cause) {
        if (cause instanceof Error e) throw e;
        if (cause instanceof RuntimeException re) return re;
        return new RuntimeException(cause);
    }
}
