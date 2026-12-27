package io.github.lijiahua1024.rotcennoc.modloadingtest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.embedded.EmbeddedCalculator;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.registries.ForgeRegistries;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministically executes and records all Criterion 2 & Requirement 4 probes (3 Mixins,
 * Access Transformer, CoreMod, Jar-in-Jar, SRG reflection, registries, config, capability,
 * network, datapacks, and client resource packs) so Real Forge and Fabric+Artynis outputs
 * can be compared identically.
 */
public final class ModLoadingProbeRecorder {
    private static volatile boolean recordingActive = false;
    private static final List<String> MIXIN_EVENTS = new ArrayList<>();
    private static volatile boolean configLoadedEventFired = false;
    private static volatile boolean commonSetupEventFired = false;
    private static volatile boolean registerCapabilitiesEventFired = false;

    private ModLoadingProbeRecorder() {}

    public static void markConfigLoaded() {
        configLoadedEventFired = true;
    }

    public static void markCommonSetup() {
        commonSetupEventFired = true;
    }

    public static void markRegisterCapabilities() {
        registerCapabilitiesEventFired = true;
    }

    public static synchronized void recordMixinEvent(String tag, String detail) {
        if (!recordingActive) return;
        MIXIN_EVENTS.add(tag + "::" + detail);
    }

    public static JsonObject runCommonProbes() {
        JsonObject common = new JsonObject();

        // 1. ModList presence
        JsonObject mods = new JsonObject();
        mods.addProperty("forge", ModList.get().isLoaded("forge"));
        mods.addProperty("rotcennoc_testmod", ModList.get().isLoaded("rotcennoc_testmod"));
        mods.addProperty("rotcennoc_modloading_test", ModList.get().isLoaded(ModLoadingTestMod.MOD_ID));
        common.add("modList", mods);

        // 2. Lifecycle events & config
        JsonObject lifecycle = new JsonObject();
        lifecycle.addProperty("configLoadedEventFired", configLoadedEventFired);
        lifecycle.addProperty("commonSetupEventFired", commonSetupEventFired);
        lifecycle.addProperty("registerCapabilitiesEventFired", registerCapabilitiesEventFired);
        lifecycle.addProperty("configMultiplier", ModLoadingTestConfig.PROBE_MULTIPLIER.get());
        lifecycle.addProperty("configLabel", ModLoadingTestConfig.PROBE_LABEL.get());
        common.add("lifecycle", lifecycle);

        // 3. Registry check
        ResourceLocation probeBlockId = new ResourceLocation(ModLoadingTestMod.MOD_ID, "probe_block");
        JsonObject reg = new JsonObject();
        reg.addProperty("blockRegistered", ForgeRegistries.BLOCKS.containsKey(probeBlockId));
        reg.addProperty("itemRegistered", ForgeRegistries.ITEMS.containsKey(probeBlockId));
        reg.addProperty("testModBlockRegistered",
                ForgeRegistries.BLOCKS.containsKey(new ResourceLocation(TestMod.MOD_ID, "test_break_block")));
        common.add("registries", reg);

        // 4. Capability token check (requires D17 CapabilityTokenSubclass)
        JsonObject cap = new JsonObject();
        cap.addProperty("capabilityNonNull", ModLoadingTestCapability.CAPABILITY != null);
        cap.addProperty("capabilityRegistered",
                ModLoadingTestCapability.CAPABILITY != null && ModLoadingTestCapability.CAPABILITY.isRegistered());
        cap.addProperty("capabilityName",
                ModLoadingTestCapability.CAPABILITY != null ? ModLoadingTestCapability.CAPABILITY.getName() : "null");
        common.add("capability", cap);

        // 5. SimpleChannel network serialization check
        JsonObject net = new JsonObject();
        var pkt = ModLoadingTestNetwork.CHANNEL.toVanillaPacket(
                new ModLoadingTestNetwork.ProbeMsg(77, "hello_probe"), NetworkDirection.PLAY_TO_SERVER);
        net.addProperty("channelRegistered", pkt != null);
        boolean isCustomPayload = pkt instanceof net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
        net.addProperty("isServerboundCustomPayload", isCustomPayload);
        net.addProperty("packetChannel",
                isCustomPayload ? ((net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket) pkt).getIdentifier().toString() : "null");
        common.add("network", net);

        // 6. Embedded Jar-in-Jar check
        JsonObject jij = new JsonObject();
        jij.addProperty("embeddedCalcResult", EmbeddedCalculator.compute(7, 13));
        jij.addProperty("embeddedResourceMarker", EmbeddedCalculator.readBundledMarker());
        common.add("embeddedJar", jij);

        // 7. Access Transformer check (LivingEntity.f_20962_ & f_20963_ widened to public non-final)
        JsonObject at = new JsonObject();
        try {
            Field f1 = LivingEntity.class.getDeclaredField("f_20962_");
            Field f2 = LivingEntity.class.getDeclaredField("f_20963_");
            int mods1 = f1.getModifiers();
            int mods2 = f2.getModifiers();
            // Do NOT call setAccessible(true): succeeds ONLY if Access Transformer widened to public
            Object v1 = f1.get(null);
            Object v2 = f2.get(null);
            MethodHandle mh1 = MethodHandles.publicLookup().findStaticGetter(LivingEntity.class, f1.getName(), f1.getType());
            Object mhVal = mh1.invoke();
            at.addProperty("f20962Public", Modifier.isPublic(mods1));
            at.addProperty("f20962NonFinal", !Modifier.isFinal(mods1));
            at.addProperty("f20963Public", Modifier.isPublic(mods2));
            at.addProperty("f20963NonFinal", !Modifier.isFinal(mods2));
            at.addProperty("directPublicGetSucceeded", v1 != null && v2 != null);
            at.addProperty("publicLookupHandleMatches", v1 == mhVal);
        } catch (Throwable t) {
            at.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        }
        common.add("accessTransformer", at);

        // 8. External Mod CoreMod check (Cow.ARTYNIS_COREMOD_MARKER added by probe_cow_marker.js)
        JsonObject cm = new JsonObject();
        try {
            Field marker = Cow.class.getField("ARTYNIS_COREMOD_MARKER");
            cm.addProperty("markerPresent", true);
            cm.addProperty("markerValue", String.valueOf(marker.get(null)));
        } catch (Throwable t) {
            cm.addProperty("markerPresent", false);
            cm.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        }
        common.add("coreMod", cm);

        // 9. Class.forName Mojang class-name string reflection check
        JsonObject classRefl = new JsonObject();
        try {
            Class<?> cowByLiteral = Class.forName("net.minecraft.world.entity.animal.Cow");
            String dynClsName = "net.minecraft.world.entity." + "LivingEntity";
            Class<?> livingByDynamic = Class.forName(dynClsName);
            classRefl.addProperty("cowLiteralMatches", cowByLiteral == Cow.class);
            classRefl.addProperty("livingDynamicMatches", livingByDynamic == LivingEntity.class);
        } catch (Throwable t) {
            classRefl.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        }
        common.add("classNameReflection", classRefl);

        return common;
    }

    public static void runServerProbesAndWrite(MinecraftServer server, ServerLevel level, Path outPath) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("side", "server");
        root.add("common", runCommonProbes());

        // Exercise all 3 Mixins + SRG field reflection deterministically
        synchronized (ModLoadingProbeRecorder.class) {
            MIXIN_EVENTS.clear();
            recordingActive = true;
        }
        JsonObject srgRefl = new JsonObject();
        Cow cow = null;
        try {
            cow = EntityType.COW.create(level);
            if (cow == null) {
                throw new IllegalStateException("Failed to create Cow entity");
            }
            cow.setPos(300.5, 100.0, 300.5);
            cow.setNoGravity(true);
            cow.setNoAi(true);
            level.addFreshEntity(cow);

            // Trigger Mixin #1 (Cow#getAmbientSound - unpatched vanilla method)
            cow.playAmbientSound();

            // Trigger Mixin #2 (LivingEntity#actuallyHurt - Forge-patched method at ForgeHooks.onLivingHurt)
            cow.invulnerableTime = 0;
            cow.hurt(level.damageSources().generic(), 3.5f);

            // Trigger Mixin #3 (rotcennoc_testmod TestBlockEntity#setVanillaVal - another mod's class)
            BlockPos bePos = new BlockPos(302, 100, 300);
            TestBlockEntity tbe = new TestBlockEntity(bePos, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState());
            tbe.setVanillaVal(987);

            // SRG-name reflection probes: ObfuscationReflectionHelper + direct literal + dynamic SRG string
            Float viaOrh = ObfuscationReflectionHelper.getPrivateValue(LivingEntity.class, cow, "f_20898_");
            Field directLit = LivingEntity.class.getDeclaredField("f_20898_");
            directLit.setAccessible(true);
            float viaDirectLit = directLit.getFloat(cow);

            String dynFieldName = "f_" + (20000 + 898) + "_";
            Field directDyn = LivingEntity.class.getDeclaredField(dynFieldName);
            directDyn.setAccessible(true);
            float viaDirectDyn = directDyn.getFloat(cow);

            srgRefl.addProperty("orhLastHurt", viaOrh != null ? viaOrh : -1.0f);
            srgRefl.addProperty("directLiteralLastHurt", viaDirectLit);
            srgRefl.addProperty("directDynamicLastHurt", viaDirectDyn);
            srgRefl.addProperty("allMatch", viaOrh != null && viaOrh == 3.5f && viaDirectLit == 3.5f && viaDirectDyn == 3.5f);
        } catch (Throwable t) {
            srgRefl.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        } finally {
            synchronized (ModLoadingProbeRecorder.class) {
                recordingActive = false;
            }
            if (cow != null) {
                cow.discard();
            }
        }
        root.add("srgReflection", srgRefl);

        JsonArray mixinArr = new JsonArray();
        synchronized (ModLoadingProbeRecorder.class) {
            for (String ev : MIXIN_EVENTS) {
                mixinArr.add(ev);
            }
        }
        root.add("mixinEvents", mixinArr);

        // Datapack probe: verify our mod's loot table was loaded by the server
        JsonObject datapack = new JsonObject();
        ResourceLocation lootId = new ResourceLocation(ModLoadingTestMod.MOD_ID, "blocks/probe_block");
        LootTable lt = server.getLootData().getLootTable(lootId);
        datapack.addProperty("lootTableLoaded", lt != null && lt != LootTable.EMPTY);
        ResourceLocation testModLootId = new ResourceLocation(TestMod.MOD_ID, "blocks/test_break_block");
        LootTable tmlt = server.getLootData().getLootTable(testModLootId);
        datapack.addProperty("testModLootTableLoaded", tmlt != null && tmlt != LootTable.EMPTY);
        root.add("datapack", datapack);

        writeJson(outPath, root);
    }

    public static void writeJson(Path outPath, JsonObject root) throws IOException {
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(
                outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n",
                StandardCharsets.UTF_8
        );
    }
}
