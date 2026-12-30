package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.datafixers.util.Either;
import com.mojang.math.Axis;
import com.mojang.math.Transformation;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.main.GameConfig;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.ChunkBufferBuilderPack;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.EffectInstance;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.client.renderer.entity.FishingHookRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.level.BlockGetter;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import java.net.Proxy;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.armortrim.TrimMaterial;
import net.minecraft.world.item.armortrim.TrimMaterials;
import net.minecraft.world.item.armortrim.TrimPattern;
import net.minecraft.world.item.armortrim.TrimPatterns;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.WaterFluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.client.event.RenderBlockScreenEffectEvent;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.client.event.sound.PlaySoundSourceEvent;
import net.minecraftforge.client.event.sound.PlayStreamingSourceEvent;
import net.minecraftforge.client.extensions.common.IClientBlockExtensions;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.client.extensions.common.IClientMobEffectExtensions;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelProperty;
import net.minecraftforge.client.settings.IKeyConflictContext;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.ModMismatchEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * First batch of 15 client-side scenarios spanning 15 distinct Minecraft client packages
 * (14 targeting active client conflict methods in patches/conflicts.json).
 *
 * <p>Scenarios only describe actions and record observations; they contain no expected values.
 */
public final class ClientScenarios {
    public static final List<String> ALL = List.of(
            "c01_keyboard_input",
            "c02_container_mouse_click",
            "c03_keybinds_screen",
            "c04_screen_init",
            "c05_tooltip_events",
            "c06_tooltip_render_color",
            "c07_hud_debug_overlay",
            "c08_block_colors",
            "c09_model_bakery_bake",
            "c10_particle_engine",
            "c11_item_renderer",
            "c12_armor_layer",
            "c13_sound_engine",
            "c14_client_network",
            "c15_screen_effect_renderer",
            "c16_reach_client",
            "c17_start_use_item",
            "c18_game_renderer_render",
            "c19_shader_instance",
            "c20_level_render",
            "c21_liquid_renderer",
            "c22_rebuild_task",
            "c17_screen_set",
            "c18_title_screen_render",
            "c19_container_tooltip",
            "c20_effect_render",
            "c21_shader_program",
            "c22_create_user_api",
            "c23_fishing_hook_render",
            "c24_light_color",
            "c25_shader_inner_ctor",
            "c26_world_open_flows",
            "c27_local_player_aistep"
    );

    public static final ResourceLocation ADDITIONAL_MODEL_LOC =
            new ResourceLocation("minecraft", "block/diamond_block");
    private static final ModelProperty<Boolean> MODEL_DATA_POS_PROP = new ModelProperty<>();
    private static final ModelProperty<String> MODEL_DATA_BE_PROP = new ModelProperty<>();

    // Mod-bus lifecycle counters/state (captured safely via deltas or deterministic snapshots)
    private static final AtomicInteger blockColorsEventCount = new AtomicInteger(0);
    private static final AtomicInteger itemColorsEventCount = new AtomicInteger(0);
    private static final AtomicInteger registerAdditionalCount = new AtomicInteger(0);
    private static final AtomicInteger modifyBakingResultCount = new AtomicInteger(0);
    private static final AtomicInteger bakingCompletedCount = new AtomicInteger(0);
    private static final AtomicBoolean lastModifySawAdditional = new AtomicBoolean(false);
    private static final AtomicBoolean lastCompleteSawAdditional = new AtomicBoolean(false);
    private static final Set<String> activeReloadStitchedAtlases = new ConcurrentSkipListSet<>();
    private static volatile Consumer<String> activeParticleIconObserver;
    private static volatile Thread activeModelDataThread;
    private static volatile Consumer<String> activeModelDataQuadsObserver;
    private static volatile Consumer<String> activeRebuildRenderTypesObserver;
    private static volatile boolean activeRebuildMultiLayer;
    private static final AtomicReference<ModMismatchEvent> lastModMismatch = new AtomicReference<>();
    private static final AtomicBoolean captureModMismatch = new AtomicBoolean(false);
    private static final AtomicBoolean captureMovementInput = new AtomicBoolean(false);
    private static final AtomicBoolean movementInputSeen = new AtomicBoolean(false);
    private static final AtomicReference<JsonObject> lastMovementInputEvent = new AtomicReference<>();

    // Active tooltip observer for c05
    private static volatile Consumer<JsonObject> activeTooltipComponentObserver;
    private static volatile Font activeTooltipExpectedCustomFont;

    // Client-verifier-only DeferredRegisters (registered ONLY inside registerModBusListeners on Dist.CLIENT
    // when -Drotcennoc.verifier.client.out is set; NEVER registered on dedicated servers!)
    private static final DeferredRegister<Block> CLIENT_BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, VerifierHarnessMod.MOD_ID);
    private static final DeferredRegister<Item> CLIENT_ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, VerifierHarnessMod.MOD_ID);
    private static final DeferredRegister<FluidType> CLIENT_FLUID_TYPES =
            DeferredRegister.create(ForgeRegistries.Keys.FLUID_TYPES, VerifierHarnessMod.MOD_ID);
    private static final DeferredRegister<Fluid> CLIENT_FLUIDS =
            DeferredRegister.create(ForgeRegistries.FLUIDS, VerifierHarnessMod.MOD_ID);
    private static final DeferredRegister<MobEffect> CLIENT_EFFECTS =
            DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, VerifierHarnessMod.MOD_ID);

    private static volatile AtomicBoolean activeDestroyEffectsFlag;
    private static volatile AtomicBoolean activeHitEffectsFlag;
    private static volatile BiConsumer<ItemDisplayContext, Integer> activeCustomRendererHook;
    private static volatile Model activeCustomDyeArmorModel;
    private static volatile Model activeCustomPlainArmorModel;
    private static volatile AtomicInteger activeLiquidOverlayChecks;

    private static final RegistryObject<Block> CANCEL_EFFECTS_BLOCK = CLIENT_BLOCKS.register("cancel_effects_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public void initializeClient(Consumer<IClientBlockExtensions> consumer) {
                    consumer.accept(new IClientBlockExtensions() {
                        @Override
                        public boolean addDestroyEffects(BlockState state, Level level, BlockPos pos, ParticleEngine manager) {
                            AtomicBoolean flag = activeDestroyEffectsFlag;
                            if (flag != null) {
                                flag.set(true);
                                return true;
                            }
                            return false;
                        }

                        @Override
                        public boolean addHitEffects(BlockState state, Level level, HitResult target, ParticleEngine manager) {
                            AtomicBoolean flag = activeHitEffectsFlag;
                            if (flag != null) {
                                flag.set(true);
                                return true;
                            }
                            return false;
                        }
                    });
                }
            });

    private static final RegistryObject<Item> CUSTOM_RENDERER_ITEM = CLIENT_ITEMS.register("custom_renderer_item",
            () -> new Item(new Item.Properties()) {
                @Override
                public void initializeClient(Consumer<IClientItemExtensions> consumer) {
                    consumer.accept(new IClientItemExtensions() {
                        private BlockEntityWithoutLevelRenderer bewlr;

                        @Override
                        public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                            if (bewlr == null) {
                                Minecraft mc = Minecraft.getInstance();
                                bewlr = new BlockEntityWithoutLevelRenderer(
                                        mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                                    @Override
                                    public void renderByItem(ItemStack stack, ItemDisplayContext dispCtx, PoseStack ps,
                                                             MultiBufferSource buf, int packedLight, int packedOverlay) {
                                        BiConsumer<ItemDisplayContext, Integer> hook = activeCustomRendererHook;
                                        if (hook != null) {
                                            hook.accept(dispCtx, packedLight);
                                        }
                                    }
                                };
                            }
                            return bewlr;
                        }
                    });
                }
            });

    private static final RegistryObject<ArmorItem> CUSTOM_DYE_ARMOR = CLIENT_ITEMS.register("custom_dye_armor",
            CustomDyeableArmorItem::new);

    private static final RegistryObject<ArmorItem> CUSTOM_PLAIN_ARMOR = CLIENT_ITEMS.register("custom_plain_armor",
            CustomPlainArmorItem::new);
    private static final RegistryObject<MobEffect> HIDDEN_TEST_EFFECT = CLIENT_EFFECTS.register("hidden_test_effect",
            HiddenTestEffect::new);
    private static final RegistryObject<Item> FISHING_ACTION_ITEM = CLIENT_ITEMS.register("fishing_action_item",
            () -> new Item(new Item.Properties()) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.FISHING_ROD_CAST;
                }
            });
    private static final RegistryObject<Block> CUSTOM_LIGHT_BLOCK = CLIENT_BLOCKS.register("custom_light_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
                    return 13;
                }
            });

    private static final RegistryObject<Block> LIQUID_OVERLAY_BLOCK = CLIENT_BLOCKS.register("liquid_overlay_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()) {
                @Override
                public boolean shouldDisplayFluidOverlay(BlockState state, BlockAndTintGetter level, BlockPos pos, FluidState fluidState) {
                    AtomicInteger counter = activeLiquidOverlayChecks;
                    if (counter != null) {
                        counter.incrementAndGet();
                        return true;
                    }
                    return false;
                }
            });

    private static final RegistryObject<FluidType> LIQUID_CUSTOM_FLUID_TYPE = CLIENT_FLUID_TYPES.register("liquid_custom_fluid",
            () -> new FluidType(FluidType.Properties.create()) {
                @Override
                public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
                    consumer.accept(new IClientFluidTypeExtensions() {
                        @Override
                        public ResourceLocation getStillTexture() {
                            return new ResourceLocation("minecraft", "block/stone");
                        }

                        @Override
                        public ResourceLocation getFlowingTexture() {
                            return new ResourceLocation("minecraft", "block/dirt");
                        }

                        @Override
                        public ResourceLocation getOverlayTexture() {
                            return new ResourceLocation("minecraft", "block/diamond_block");
                        }

                        @Override
                        public int getTintColor(FluidState state, BlockAndTintGetter getter, BlockPos pos) {
                            return 0x80336699;
                        }
                    });
                }
            });

    private static final RegistryObject<Fluid> LIQUID_CUSTOM_FLUID = CLIENT_FLUIDS.register("liquid_custom_fluid",
            () -> new WaterFluid.Source() {
                @Override
                public boolean isSame(Fluid other) {
                    return other == this;
                }

                @Override
                public FluidType getFluidType() {
                    return LIQUID_CUSTOM_FLUID_TYPE.get();
                }
            });

    private static final RegistryObject<FluidType> LIQUID_NO_OVERLAY_FLUID_TYPE = CLIENT_FLUID_TYPES.register("liquid_no_overlay_fluid",
            () -> new FluidType(FluidType.Properties.create()) {
                @Override
                public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
                    consumer.accept(new IClientFluidTypeExtensions() {
                        @Override
                        public ResourceLocation getStillTexture() {
                            return new ResourceLocation("minecraft", "block/stone");
                        }

                        @Override
                        public ResourceLocation getFlowingTexture() {
                            return new ResourceLocation("minecraft", "block/dirt");
                        }

                        @Override
                        public @Nullable ResourceLocation getOverlayTexture() {
                            return null;
                        }

                        @Override
                        public int getTintColor(FluidState state, BlockAndTintGetter getter, BlockPos pos) {
                            return 0xFF4488CC;
                        }
                    });
                }
            });

    private static final RegistryObject<Fluid> LIQUID_NO_OVERLAY_FLUID = CLIENT_FLUIDS.register("liquid_no_overlay_fluid",
            () -> new WaterFluid.Source() {
                @Override
                public boolean isSame(Fluid other) {
                    return other == this;
                }

                @Override
                public FluidType getFluidType() {
                    return LIQUID_NO_OVERLAY_FLUID_TYPE.get();
                }
            });

    @FunctionalInterface
    private interface BiConsumer<A, B> {
        void accept(A a, B b);
    }

    private ClientScenarios() {
    }

    /**
     * Registers client-only mod-bus listeners. Called ONLY when {@code Dist.CLIENT} and
     * {@code -Drotcennoc.verifier.client.out} are set (never loaded on dedicated servers).
     */
    public static void registerModBusListeners(IEventBus modBus) {
        modBus.addListener((ModMismatchEvent ev) -> {
            if (captureModMismatch.get()) {
                lastModMismatch.set(ev);
            }
        });
        MinecraftForge.EVENT_BUS.addListener((MovementInputUpdateEvent ev) -> {
            if (captureMovementInput.get() && movementInputSeen.compareAndSet(false, true)) {
                JsonObject d = new JsonObject();
                d.addProperty("forward", ev.getInput().forwardImpulse);
                d.addProperty("left", ev.getInput().leftImpulse);
                d.addProperty("jumping", ev.getInput().jumping);
                d.addProperty("shift", ev.getInput().shiftKeyDown);
                lastMovementInputEvent.set(d);
            }
        });
        CLIENT_BLOCKS.register(modBus);
        CLIENT_ITEMS.register(modBus);
        CLIENT_FLUID_TYPES.register(modBus);
        CLIENT_FLUIDS.register(modBus);
        CLIENT_EFFECTS.register(modBus);
        modBus.addListener((RegisterColorHandlersEvent.Block ev) -> {
            blockColorsEventCount.incrementAndGet();
            ev.register((state, level, pos, tintIndex) -> 0x112233 + tintIndex * 0x010101,
                    TestMod.TEST_BREAK_BLOCK.get());
        });

        modBus.addListener((RegisterColorHandlersEvent.Item ev) -> {
            itemColorsEventCount.incrementAndGet();
            ev.register((stack, tintIndex) -> 0x445566 + tintIndex * 0x010101,
                    TestMod.TEST_BREAK_BLOCK_ITEM.get());
        });

        modBus.addListener((RegisterClientTooltipComponentFactoriesEvent ev) ->
                ev.register(TestTooltipData.class, TestClientTooltipComponent::new));

        modBus.addListener((ModelEvent.RegisterAdditional ev) -> {
            registerAdditionalCount.incrementAndGet();
            ev.register(ADDITIONAL_MODEL_LOC);
        });

        modBus.addListener((ModelEvent.ModifyBakingResult ev) -> {
            modifyBakingResultCount.incrementAndGet();
            lastModifySawAdditional.set(ev.getModels().containsKey(ADDITIONAL_MODEL_LOC));
            // Wrap TestMod.TEST_ENTITY_BLOCK model to distinguish ModelData-aware getTexture vs getParticleIcon
            ResourceLocation entityBlockModelLoc =
                    BlockModelShaper.stateToModelLocation(TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState());
            BakedModel orig = ev.getModels().get(entityBlockModelLoc);
            if (orig != null) {
                ev.getModels().put(entityBlockModelLoc, new ModelDataSpriteWrapper(orig));
            }
        });

        modBus.addListener((ModelEvent.BakingCompleted ev) -> {
            bakingCompletedCount.incrementAndGet();
            lastCompleteSawAdditional.set(ev.getModels().containsKey(ADDITIONAL_MODEL_LOC));
        });

        modBus.addListener((TextureStitchEvent.Post ev) ->
                activeReloadStitchedAtlases.add(ev.getAtlas().location().toString()));
    }

    public interface ScenarioTask {
        /** Runs one client tick step. Returns true when completed. */
        boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception;

        /** Always invoked on finish, crash, or abort to restore clean client state. */
        default void cleanup(Minecraft mc) {
        }
    }

    public static ScenarioTask createTask(String name, String worldName) {
        return switch (name) {
            case "c01_keyboard_input" -> syncTask(ClientScenarios::runC01KeyboardInput);
            case "c02_container_mouse_click" -> syncTask(ClientScenarios::runC02ContainerMouseClick);
            case "c03_keybinds_screen" -> syncTask(ClientScenarios::runC03KeybindsScreen);
            case "c04_screen_init" -> syncTask(ClientScenarios::runC04ScreenInit);
            case "c05_tooltip_events" -> syncTask(ClientScenarios::runC05TooltipEvents);
            case "c06_tooltip_render_color" -> syncTask(ClientScenarios::runC06TooltipRenderColor);
            case "c07_hud_debug_overlay" -> syncTask(ClientScenarios::runC07HudDebugOverlay);
            case "c08_block_colors" -> syncTask(ClientScenarios::runC08BlockColors);
            case "c09_model_bakery_bake" -> new C09ModelBakeryTask();
            case "c10_particle_engine" -> syncTask(ClientScenarios::runC10ParticleEngine);
            case "c11_item_renderer" -> syncTask(ClientScenarios::runC11ItemRenderer);
            case "c12_armor_layer" -> syncTask(ClientScenarios::runC12ArmorLayer);
            case "c13_sound_engine" -> syncTask(ClientScenarios::runC13SoundEngine);
            case "c14_client_network" -> new C14ClientNetworkTask(worldName);
            case "c15_screen_effect_renderer" -> syncTask(ClientScenarios::runC15ScreenEffectRenderer);
            case "c16_reach_client" -> new C16ReachClientTask();
            case "c17_start_use_item" -> new C17StartUseItemTask();
            case "c18_game_renderer_render" -> syncTask(ClientScenarios::runC18GameRendererRender);
            case "c19_shader_instance" -> syncTask(ClientScenarios::runC19ShaderInstance);
            case "c20_level_render" -> new C20LevelRenderTask();
            case "c21_liquid_renderer" -> syncTask(ClientScenarios::runC21LiquidRenderer);
            case "c22_rebuild_task" -> new C22RebuildTask();
            case "c17_screen_set" -> syncTask(ClientScenarios::runC17ScreenSet);
            case "c18_title_screen_render" -> syncTask(ClientScenarios::runC18TitleScreenRender);
            case "c19_container_tooltip" -> syncTask(ClientScenarios::runC19ContainerTooltip);
            case "c20_effect_render" -> syncTask(ClientScenarios::runC20EffectRender);
            case "c21_shader_program" -> syncTask(ClientScenarios::runC21ShaderProgram);
            case "c22_create_user_api" -> syncTask(ClientScenarios::runC22CreateUserApi);
            case "c23_fishing_hook_render" -> syncTask(ClientScenarios::runC23FishingHookRender);
            case "c24_light_color" -> syncTask(ClientScenarios::runC24LightColor);
            case "c25_shader_inner_ctor" -> syncTask(ClientScenarios::runC25ShaderInnerCtor);
            case "c26_world_open_flows" -> new C26WorldOpenFlowsTask(worldName);
            case "c27_local_player_aistep" -> new C27LocalPlayerAiStepTask();
            default -> throw new IllegalArgumentException("Unknown client scenario: " + name);
        };
    }

    @FunctionalInterface
    private interface SyncRunner {
        void run(Minecraft mc, ClientScenarioContext ctx) throws Exception;
    }

    private static ScenarioTask syncTask(SyncRunner r) {
        return (mc, ctx) -> {
            r.run(mc, ctx);
            return true;
        };
    }

    public static void stabilizeWorldAndPlayer(Minecraft mc) {
        if (mc.player != null) {
            mc.player.setPos(0.5, -60.0, 0.5);
            mc.player.setDeltaMovement(Vec3.ZERO);
            mc.player.setYRot(0.0f);
            mc.player.setXRot(15.0f);
            mc.player.yRotO = 0.0f;
            mc.player.xRotO = 15.0f;
            mc.player.setRemainingFireTicks(0);
        }
        MinecraftServer srv = mc.getSingleplayerServer();
        if (srv != null) {
            srv.execute(() -> {
                ServerLevel overworld = srv.overworld();
                GameRules rules = srv.getGameRules();
                rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, srv);
                rules.getRule(GameRules.RULE_DAYLIGHT).set(false, srv);
                rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, srv);
                rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, srv);
                overworld.setDayTime(6000L);
                overworld.setWeatherParameters(100000, 0, false, false);
            });
        }
    }

    // =========================================================================
    // C01: net.minecraft.client.KeyboardHandler#m_90893_ (keyPress)
    // =========================================================================
    private static void runC01KeyboardInput(Minecraft mc, ClientScenarioContext ctx) {
        final String[] phase = {"normal"};
        final boolean[] cancelPressPre = {false};
        final boolean[] cancelReleasePre = {false};

        Consumer<ScreenEvent.KeyPressed.Pre> onPressPre = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", ev.getKeyCode());
            d.addProperty("scan", ev.getScanCode());
            d.addProperty("mods", ev.getModifiers());
            d.addProperty("screen", ev.getScreen().getClass().getSimpleName());
            if (cancelPressPre[0]) {
                ev.setCanceled(true);
            }
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("ScreenEvent.KeyPressed.Pre", d);
        };
        Consumer<ScreenEvent.KeyPressed.Post> onPressPost = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", ev.getKeyCode());
            d.addProperty("mods", ev.getModifiers());
            ctx.recordEvent("ScreenEvent.KeyPressed.Post", d);
        };
        Consumer<ScreenEvent.KeyReleased.Pre> onRelPre = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", ev.getKeyCode());
            d.addProperty("mods", ev.getModifiers());
            if (cancelReleasePre[0]) {
                ev.setCanceled(true);
            }
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("ScreenEvent.KeyReleased.Pre", d);
        };
        Consumer<ScreenEvent.KeyReleased.Post> onRelPost = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", ev.getKeyCode());
            d.addProperty("mods", ev.getModifiers());
            ctx.recordEvent("ScreenEvent.KeyReleased.Post", d);
        };
        Consumer<InputEvent.Key> onKeyInput = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", ev.getKey());
            d.addProperty("action", ev.getAction());
            d.addProperty("mods", ev.getModifiers());
            ctx.recordEvent("InputEvent.Key", d);
        };

        MinecraftForge.EVENT_BUS.addListener(onPressPre);
        MinecraftForge.EVENT_BUS.addListener(onPressPost);
        MinecraftForge.EVENT_BUS.addListener(onRelPre);
        MinecraftForge.EVENT_BUS.addListener(onRelPost);
        MinecraftForge.EVENT_BUS.addListener(onKeyInput);
        try {
            long win = mc.getWindow().getWindow();
            KeySpyScreen screen = new KeySpyScreen(ctx, phase);
            mc.setScreen(screen);

            // 1. Uncanceled key press + release (screen returns false -> Post fires)
            phase[0] = "screen_unhandled";
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_J, 0, GLFW.GLFW_PRESS, 0);
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_J, 0, GLFW.GLFW_RELEASE, 0);

            // 2. Screen handles key (returns true -> Post must NOT fire)
            phase[0] = "screen_handled";
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_K, 0, GLFW.GLFW_PRESS, 0);
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_K, 0, GLFW.GLFW_RELEASE, 0);

            // 3. Cancel in KeyPressed.Pre & KeyReleased.Pre (screen callback + Post must NOT fire)
            phase[0] = "pre_canceled";
            cancelPressPre[0] = true;
            cancelReleasePre[0] = true;
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_L, 0, GLFW.GLFW_PRESS, 0);
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_L, 0, GLFW.GLFW_RELEASE, 0);

            // 4. In-world (screen == null): InputEvent.Key still fires
            cancelPressPre[0] = false;
            cancelReleasePre[0] = false;
            mc.setScreen(null);
            phase[0] = "in_world";
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_J, 0, GLFW.GLFW_PRESS, 0);
            mc.keyboardHandler.keyPress(win, GLFW.GLFW_KEY_J, 0, GLFW.GLFW_RELEASE, 0);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onPressPre);
            MinecraftForge.EVENT_BUS.unregister(onPressPost);
            MinecraftForge.EVENT_BUS.unregister(onRelPre);
            MinecraftForge.EVENT_BUS.unregister(onRelPost);
            MinecraftForge.EVENT_BUS.unregister(onKeyInput);
            mc.setScreen(null);
            KeyMapping.releaseAll();
        }
    }

    private static final class KeySpyScreen extends Screen {
        private final ClientScenarioContext ctx;
        private final String[] phase;

        KeySpyScreen(ClientScenarioContext ctx, String[] phase) {
            super(Component.literal("KeySpyScreen"));
            this.ctx = ctx;
            this.phase = phase;
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            boolean consume = (keyCode == GLFW.GLFW_KEY_K);
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", keyCode);
            d.addProperty("consumed", consume);
            ctx.recordScreen("KeySpyScreen.keyPressed", d);
            return consume;
        }

        @Override
        public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
            boolean consume = (keyCode == GLFW.GLFW_KEY_K);
            JsonObject d = new JsonObject();
            d.addProperty("phase", phase[0]);
            d.addProperty("key", keyCode);
            d.addProperty("consumed", consume);
            ctx.recordScreen("KeySpyScreen.keyReleased", d);
            return consume;
        }
    }

    // =========================================================================
    // C02: net.minecraft.client.gui.screens.inventory.AbstractContainerScreen#m_6375_ (mouseClicked)
    // =========================================================================
    private static void runC02ContainerMouseClick(Minecraft mc, ClientScenarioContext ctx) {
        KeyMapping pickKey = mc.options.keyPickItem;
        IKeyConflictContext origCtx = pickKey.getKeyConflictContext();
        KeyModifier origMod = pickKey.getKeyModifier();
        InputConstants.Key origKey = pickKey.getKey();
        GameType origMode = mc.gameMode != null ? mc.gameMode.getPlayerMode() : GameType.CREATIVE;

        try {
            // Case 1: Left-click on a slot positioned OUTSIDE the GUI bounding box
            // Forge sets `if (slot != null) flag1 = false;` so slotId stays 0 (not -999 drop!).
            TestContainerScreen s1 = new TestContainerScreen(mc.player.getInventory(), ctx, "outside_slot_left");
            mc.setScreen(s1);
            double outX = s1.getGuiLeft() - 30 + 8;
            double outY = s1.getGuiTop() + 10 + 8;
            boolean r1 = s1.mouseClicked(outX, outY, 0);
            JsonObject d1 = new JsonObject();
            d1.addProperty("case", "outside_slot_left");
            d1.addProperty("returned", r1);
            d1.addProperty("hasClickedOutside", s1.checkOutside(outX, outY, 0));
            ctx.recordReturn("AbstractContainerScreen.mouseClicked", d1);

            // Case 2: Creative mode, keyPickItem restricted to IN_GAME conflict context.
            // While screen is open, Forge isActiveAndMatches(MOUSE_MIDDLE) is false; vanilla matchesMouse(2)&&hasInfiniteItems is true!
            if (mc.gameMode != null) {
                mc.gameMode.setLocalMode(GameType.CREATIVE);
            }
            pickKey.setKeyConflictContext(KeyConflictContext.IN_GAME);
            pickKey.setKeyModifierAndCode(KeyModifier.NONE, InputConstants.Type.MOUSE.getOrCreate(2));
            TestContainerScreen s2 = new TestContainerScreen(mc.player.getInventory(), ctx, "middle_creative_ingame_ctx");
            mc.setScreen(s2);
            double inX = s2.getGuiLeft() + 20 + 8;
            double inY = s2.getGuiTop() + 20 + 8;
            boolean r2 = s2.mouseClicked(inX, inY, 2);
            JsonObject d2 = new JsonObject();
            d2.addProperty("case", "middle_creative_ingame_ctx");
            d2.addProperty("returned", r2);
            ctx.recordReturn("AbstractContainerScreen.mouseClicked", d2);

            // Case 3: Survival mode (hasInfiniteItems == false), keyPickItem context UNIVERSAL.
            // Forge isActiveAndMatches(MOUSE_MIDDLE) is true -> fires ClickType.CLONE; vanilla skips click block!
            if (mc.gameMode != null) {
                mc.gameMode.setLocalMode(GameType.SURVIVAL);
            }
            pickKey.setKeyConflictContext(KeyConflictContext.UNIVERSAL);
            TestContainerScreen s3 = new TestContainerScreen(mc.player.getInventory(), ctx, "middle_survival_universal");
            mc.setScreen(s3);
            boolean r3 = s3.mouseClicked(s3.getGuiLeft() + 20 + 8, s3.getGuiTop() + 20 + 8, 2);
            JsonObject d3 = new JsonObject();
            d3.addProperty("case", "middle_survival_universal");
            d3.addProperty("returned", r3);
            ctx.recordReturn("AbstractContainerScreen.mouseClicked", d3);

            // Case 4: Middle-click with non-empty carried stack -> quickCraftingType = 2
            TestContainerScreen s4 = new TestContainerScreen(mc.player.getInventory(), ctx, "middle_quickcraft_carried");
            mc.setScreen(s4);
            s4.getMenu().setCarried(new ItemStack(Items.EMERALD, 4));
            double qx = s4.getGuiLeft() + 20 + 8;
            double qy = s4.getGuiTop() + 20 + 8;
            boolean r4 = s4.mouseClicked(qx, qy, 2);
            boolean qcActive = s4.isQuickCraftingFlag();
            int qcType = s4.getQuickCraftingType();
            s4.mouseReleased(qx, qy, 2);
            JsonObject d4 = new JsonObject();
            d4.addProperty("case", "middle_quickcraft_carried");
            d4.addProperty("returned", r4);
            d4.addProperty("quickCraftingStarted", qcActive);
            d4.addProperty("quickCraftingType", qcType);
            ctx.recordReturn("AbstractContainerScreen.mouseClicked", d4);
        } finally {
            mc.setScreen(null);
            pickKey.setKeyConflictContext(origCtx);
            pickKey.setKeyModifierAndCode(origMod, origKey);
            KeyMapping.resetMapping();
            if (mc.gameMode != null) {
                mc.gameMode.setLocalMode(origMode);
            }
        }
    }

    private static final class TestContainerMenu extends AbstractContainerMenu {
        TestContainerMenu() {
            super(null, 1);
            SimpleContainer inv = new SimpleContainer(2);
            inv.setItem(0, new ItemStack(Items.DIAMOND, 4));
            inv.setItem(1, new ItemStack(Items.GOLD_INGOT, 8));
            this.addSlot(new Slot(inv, 0, -30, 10)); // outside GUI box
            this.addSlot(new Slot(inv, 1, 20, 20));  // inside GUI box
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }

    private static final class TestContainerScreen extends AbstractContainerScreen<TestContainerMenu> {
        private final ClientScenarioContext ctx;
        private final String caseName;

        TestContainerScreen(Inventory playerInv, ClientScenarioContext ctx, String caseName) {
            super(new TestContainerMenu(), playerInv, Component.literal("TestContainer"));
            this.ctx = ctx;
            this.caseName = caseName;
        }

        boolean checkOutside(double mx, double my, int button) {
            return this.hasClickedOutside(mx, my, this.leftPos, this.topPos, button);
        }

        boolean isQuickCraftingFlag() {
            return this.isQuickCrafting;
        }

        int getQuickCraftingType() {
            for (String fname : List.of("f_97717_", "quickCraftingType")) {
                try {
                    Field f = AbstractContainerScreen.class.getDeclaredField(fname);
                    f.setAccessible(true);
                    return f.getInt(this);
                } catch (NoSuchFieldException ignored) {
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("Failed reading AbstractContainerScreen.quickCraftingType", e);
                }
            }
            throw new IllegalStateException("AbstractContainerScreen.quickCraftingType field not found");
        }

        @Override
        protected void renderBg(GuiGraphics gg, float partialTick, int mouseX, int mouseY) {
        }

        @Override
        protected void slotClicked(@Nullable Slot slot, int slotId, int mouseButton, ClickType type) {
            JsonObject d = new JsonObject();
            d.addProperty("case", caseName);
            d.addProperty("slotIndex", slot == null ? -1 : slot.index);
            d.addProperty("slotId", slotId);
            d.addProperty("mouseButton", mouseButton);
            d.addProperty("clickType", type.name());
            d.addProperty("carried", this.menu.getCarried().isEmpty() ? "empty"
                    : this.menu.getCarried().getItem().toString() + "x" + this.menu.getCarried().getCount());
            ctx.recordScreen("AbstractContainerScreen.slotClicked", d);
        }
    }

    // =========================================================================
    // C03: net.minecraft.client.gui.screens.controls.KeyBindsScreen#m_268771_ (Reset All) + m_7933_/m_7920_
    // =========================================================================
    private static void runC03KeybindsScreen(Minecraft mc, ClientScenarioContext ctx) {
        KeyMapping targetKey = mc.options.keyJump;
        KeyModifier origMod = targetKey.getKeyModifier();
        InputConstants.Key origKey = targetKey.getKey();

        try {
            // Bind keyJump to SHIFT + B (non-default key AND non-default modifier)
            targetKey.setKeyModifierAndCode(KeyModifier.SHIFT, InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_B));
            KeyMapping.resetMapping();

            KeyBindsScreen screen = new KeyBindsScreen(null, mc.options);
            mc.setScreen(screen);

            Button resetAllBtn = null;
            int buttonCount = 0;
            for (GuiEventListener child : screen.children()) {
                if (child instanceof Button b) {
                    buttonCount++;
                    if (b.getMessage().equals(Component.translatable("controls.resetAll"))) {
                        resetAllBtn = b;
                    }
                }
            }

            JsonObject before = new JsonObject();
            before.addProperty("screen", "KeyBindsScreen");
            before.addProperty("buttonCount", buttonCount);
            before.addProperty("resetAllFound", resetAllBtn != null);
            before.addProperty("resetAllActiveBefore", resetAllBtn != null && resetAllBtn.active);
            before.addProperty("keyBefore", targetKey.getKey().getName());
            before.addProperty("modifierBefore", targetKey.getKeyModifier().name());
            before.addProperty("isDefaultBefore", targetKey.isDefault());
            ctx.recordScreen("KeyBindsScreen.beforeResetAll", before);

            // Programmatically click the Reset All button (executes KeyBindsScreen#m_268771_)
            if (resetAllBtn != null) {
                double bx = resetAllBtn.getX() + resetAllBtn.getWidth() / 2.0;
                double by = resetAllBtn.getY() + resetAllBtn.getHeight() / 2.0;
                screen.mouseClicked(bx, by, 0);
                screen.mouseReleased(bx, by, 0);
            }

            JsonObject afterReset = new JsonObject();
            afterReset.addProperty("keyAfterReset", targetKey.getKey().getName());
            afterReset.addProperty("modifierAfterReset", targetKey.getKeyModifier().name());
            afterReset.addProperty("isDefaultAfterReset", targetKey.isDefault());
            afterReset.addProperty("resetAllActiveAfter", resetAllBtn != null && resetAllBtn.active);
            ctx.recordKeybind("KeyBindsScreen.afterResetAll", afterReset);

            // Also test KeyBindsScreen#keyPressed (m_7933_) & keyReleased (m_7920_) modifier chord binding:
            // 1) Press LEFT_SHIFT -> Forge keeps selectedKey non-null waiting for second key
            screen.selectedKey = targetKey;
            screen.keyPressed(GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
            boolean keptSelectedAfterShift = (screen.selectedKey == targetKey);
            // 2) Release LEFT_SHIFT -> Forge binds LEFT_SHIFT and clears selectedKey
            screen.keyReleased(GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
            boolean clearedOnShiftRelease = (screen.selectedKey == null);
            String keyAfterShiftRelease = targetKey.getKey().getName();
            String modAfterShiftRelease = targetKey.getKeyModifier().name();

            // 3) Press LEFT_SHIFT then press H without releasing -> Forge binds SHIFT + H via setKeyModifierAndCode(null, KEY_H)
            screen.selectedKey = targetKey;
            screen.keyPressed(GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
            screen.keyPressed(GLFW.GLFW_KEY_H, 0, 0);
            String keyAfterShiftH = targetKey.getKey().getName();
            String modAfterShiftH = targetKey.getKeyModifier().name();
            boolean clearedAfterShiftH = (screen.selectedKey == null);

            // 4) Bind SHIFT + G, then press ESCAPE to clear both key and modifier
            targetKey.setKeyModifierAndCode(KeyModifier.SHIFT, InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_G));
            screen.selectedKey = targetKey;
            screen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0);

            JsonObject chord = new JsonObject();
            chord.addProperty("keptSelectedAfterShift", keptSelectedAfterShift);
            chord.addProperty("clearedOnShiftRelease", clearedOnShiftRelease);
            chord.addProperty("keyAfterShiftRelease", keyAfterShiftRelease);
            chord.addProperty("modAfterShiftRelease", modAfterShiftRelease);
            chord.addProperty("keyAfterShiftH", keyAfterShiftH);
            chord.addProperty("modAfterShiftH", modAfterShiftH);
            chord.addProperty("clearedAfterShiftH", clearedAfterShiftH);
            chord.addProperty("keyAfterEscape", targetKey.getKey().getName());
            chord.addProperty("modAfterEscape", targetKey.getKeyModifier().name());
            chord.addProperty("selectedAfterEscapeNull", screen.selectedKey == null);
            ctx.recordKeybind("KeyBindsScreen.modifierChords", chord);
        } finally {
            mc.setScreen(null);
            targetKey.setKeyModifierAndCode(origMod, origKey);
            KeyMapping.resetMapping();
        }
    }

    // =========================================================================
    // C04: net.minecraft.client.gui.screens.Screen#m_6575_ (init)
    // =========================================================================
    private static void runC04ScreenInit(Minecraft mc, ClientScenarioContext ctx) {
        final String[] pass = {"normal"};
        final boolean[] cancelInitPre = {false};
        final int[] injectedClicks = {0};

        Consumer<ScreenEvent.Opening> onOpening = ev -> {
            if (!(ev.getNewScreen() instanceof TestButtonScreen)) return;
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("newScreen", ev.getNewScreen().getClass().getSimpleName());
            ctx.recordEvent("ScreenEvent.Opening", d);
        };
        Consumer<ScreenEvent.Closing> onClosing = ev -> {
            if (!(ev.getScreen() instanceof TestButtonScreen)) return;
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("screen", ev.getScreen().getClass().getSimpleName());
            ctx.recordEvent("ScreenEvent.Closing", d);
        };
        Consumer<ScreenEvent.Init.Pre> onInitPre = ev -> {
            if (!(ev.getScreen() instanceof TestButtonScreen)) return;
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("existingChildren", ev.getListenersList().size());
            if (cancelInitPre[0]) {
                ev.setCanceled(true);
                ev.addListener(Button.builder(Component.literal("pre_injected"), b -> injectedClicks[0] += 10)
                        .bounds(10, 40, 80, 20).build());
            }
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("ScreenEvent.Init.Pre", d);
        };
        Consumer<ScreenEvent.Init.Post> onInitPost = ev -> {
            if (!(ev.getScreen() instanceof TestButtonScreen)) return;
            ev.addListener(Button.builder(Component.literal("post_injected"), b -> injectedClicks[0]++)
                    .bounds(10, 70, 80, 20).build());
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("childrenAfterPostAdd", ev.getListenersList().size());
            ctx.recordEvent("ScreenEvent.Init.Post", d);
        };

        MinecraftForge.EVENT_BUS.addListener(onOpening);
        MinecraftForge.EVENT_BUS.addListener(onClosing);
        MinecraftForge.EVENT_BUS.addListener(onInitPre);
        MinecraftForge.EVENT_BUS.addListener(onInitPost);
        try {
            // Pass 1: Normal open -> screen.init() runs + Init.Post adds widget -> click both buttons
            pass[0] = "normal";
            cancelInitPre[0] = false;
            TestButtonScreen s1 = new TestButtonScreen(ctx, pass);
            mc.setScreen(s1);
            recordButtonSummary(ctx, "pass1_opened", s1);
            // Click primary button at (10+40, 10+10) and post_injected at (10+40, 70+10)
            s1.mouseClicked(50, 20, 0);
            s1.mouseReleased(50, 20, 0);
            s1.mouseClicked(50, 80, 0);
            s1.mouseReleased(50, 80, 0);
            JsonObject clickRes1 = new JsonObject();
            clickRes1.addProperty("pass", "normal");
            clickRes1.addProperty("primaryClicks", s1.primaryClicks);
            clickRes1.addProperty("injectedClicks", injectedClicks[0]);
            ctx.recordScreen("TestButtonScreen.clicks", clickRes1);

            // Pass 2: Cancel Init.Pre -> screen.init() skipped, pre_injected + post_injected present
            pass[0] = "pre_canceled";
            cancelInitPre[0] = true;
            injectedClicks[0] = 0;
            TestButtonScreen s2 = new TestButtonScreen(ctx, pass);
            mc.setScreen(s2);
            recordButtonSummary(ctx, "pass2_pre_canceled", s2);
            // Click pre_injected at (50, 50)
            s2.mouseClicked(50, 50, 0);
            s2.mouseReleased(50, 50, 0);
            JsonObject clickRes2 = new JsonObject();
            clickRes2.addProperty("pass", "pre_canceled");
            clickRes2.addProperty("primaryClicks", s2.primaryClicks);
            clickRes2.addProperty("injectedClicks", injectedClicks[0]);
            ctx.recordScreen("TestButtonScreen.clicks", clickRes2);

            // Close screen
            pass[0] = "closing";
            mc.setScreen(null);
            JsonObject closed = new JsonObject();
            closed.addProperty("screenAfterCloseNull", mc.screen == null);
            ctx.recordScreen("Screen.closed", closed);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onOpening);
            MinecraftForge.EVENT_BUS.unregister(onClosing);
            MinecraftForge.EVENT_BUS.unregister(onInitPre);
            MinecraftForge.EVENT_BUS.unregister(onInitPost);
            mc.setScreen(null);
        }
    }

    private static void recordButtonSummary(ClientScenarioContext ctx, String label, Screen screen) {
        JsonObject d = new JsonObject();
        d.addProperty("label", label);
        d.addProperty("screen", screen.getClass().getSimpleName());
        JsonArray btns = new JsonArray();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget w) {
                JsonObject b = new JsonObject();
                b.addProperty("text", w.getMessage().getString());
                b.addProperty("x", w.getX());
                b.addProperty("y", w.getY());
                b.addProperty("w", w.getWidth());
                b.addProperty("h", w.getHeight());
                b.addProperty("active", w.active);
                b.addProperty("visible", w.visible);
                btns.add(b);
            }
        }
        d.add("widgets", btns);
        ctx.recordScreen("Screen.widgets", d);
    }

    private static final class TestButtonScreen extends Screen {
        private final ClientScenarioContext ctx;
        private final String[] pass;
        int primaryClicks = 0;

        TestButtonScreen(ClientScenarioContext ctx, String[] pass) {
            super(Component.literal("TestButtonScreen"));
            this.ctx = ctx;
            this.pass = pass;
        }

        @Override
        protected void init() {
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            ctx.recordScreen("TestButtonScreen.initCalled", d);
            this.addRenderableWidget(Button.builder(Component.literal("primary_btn"), b -> primaryClicks++)
                    .bounds(10, 10, 80, 20).build());
        }
    }

    // =========================================================================
    // C17: Minecraft#m_91152_ (setScreen) ScreenEvent.Opening/Closing + gui layers
    // =========================================================================
    private static void runC17ScreenSet(Minecraft mc, ClientScenarioContext ctx) {
        final String[] pass = {"init"};
        final String[] action = {"normal"};
        final TrackedScreen[] replacement = {null};
        final List<String> events = new ArrayList<>();

        Consumer<ScreenEvent.Opening> onOpening = ev -> {
            String oldName = screenId(ev.getCurrentScreen());
            String newName = screenId(ev.getNewScreen());
            events.add("Opening:" + pass[0] + ":" + oldName + "->" + newName);
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("oldScreen", oldName);
            d.addProperty("newScreen", newName);
            if ("cancel".equals(action[0])) {
                ev.setCanceled(true);
                d.addProperty("canceled", true);
            } else if ("replace".equals(action[0])) {
                ev.setNewScreen(replacement[0]);
                d.addProperty("replacedWith", screenId(replacement[0]));
            }
            ctx.recordEvent("ScreenEvent.Opening", d);
        };
        Consumer<ScreenEvent.Closing> onClosing = ev -> {
            String name = screenId(ev.getScreen());
            events.add("Closing:" + pass[0] + ":" + name);
            JsonObject d = new JsonObject();
            d.addProperty("pass", pass[0]);
            d.addProperty("screen", name);
            ctx.recordEvent("ScreenEvent.Closing", d);
        };

        MinecraftForge.EVENT_BUS.addListener(onOpening);
        MinecraftForge.EVENT_BUS.addListener(onClosing);
        try {
            mc.setScreen(null);

            pass[0] = "open_a";
            action[0] = "normal";
            TrackedScreen a = new TrackedScreen("A", ctx);
            mc.setScreen(a);
            recordScreenSet(ctx, pass[0], mc, a);

            pass[0] = "replace_a_with_b";
            TrackedScreen b = new TrackedScreen("B", ctx);
            mc.setScreen(b);
            recordScreenSet(ctx, pass[0], mc, a, b);

            pass[0] = "same_b";
            mc.setScreen(b);
            recordScreenSet(ctx, pass[0], mc, b);

            pass[0] = "cancel_open_c";
            action[0] = "cancel";
            TrackedScreen c = new TrackedScreen("C", ctx);
            mc.setScreen(c);
            recordScreenSet(ctx, pass[0], mc, b, c);

            pass[0] = "replace_b_with_e";
            action[0] = "replace";
            TrackedScreen e = new TrackedScreen("E", ctx);
            replacement[0] = e;
            TrackedScreen d = new TrackedScreen("D", ctx);
            mc.setScreen(d);
            recordScreenSet(ctx, pass[0], mc, b, d, e);

            pass[0] = "clear_gui_layer";
            action[0] = "normal";
            TrackedScreen layer = new TrackedScreen("Layer", ctx);
            net.minecraftforge.client.ForgeHooksClient.pushGuiLayer(mc, layer);
            TrackedScreen next = new TrackedScreen("Next", ctx);
            mc.setScreen(next);
            recordScreenSet(ctx, pass[0], mc, e, layer, next);

            pass[0] = "close_to_null";
            mc.setScreen(null);
            JsonObject closed = new JsonObject();
            closed.addProperty("pass", pass[0]);
            closed.addProperty("screenIsNull", mc.screen == null);
            closed.addProperty("nextRemoved", next.removedCalls);
            ctx.recordScreen("Screen.setClosed", closed);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onOpening);
            MinecraftForge.EVENT_BUS.unregister(onClosing);
            mc.setScreen(null);
        }
    }

    private static String screenId(Screen screen) {
        if (screen == null) return "null";
        if (screen instanceof TrackedScreen t) return t.id;
        return screen.getClass().getSimpleName();
    }

    private static void recordScreenSet(ClientScenarioContext ctx, String pass, Minecraft mc, TrackedScreen... screens) {
        JsonObject d = new JsonObject();
        d.addProperty("pass", pass);
        d.addProperty("current", screenId(mc.screen));
        JsonArray arr = new JsonArray();
        for (TrackedScreen s : screens) {
            JsonObject o = new JsonObject();
            o.addProperty("id", s.id);
            o.addProperty("initCalls", s.initCalls);
            o.addProperty("removedCalls", s.removedCalls);
            arr.add(o);
        }
        d.add("screens", arr);
        ctx.recordScreen("Screen.setScreen", d);
    }

    private static final class TrackedScreen extends Screen {
        final String id;
        private final ClientScenarioContext ctx;
        int initCalls;
        int removedCalls;

        TrackedScreen(String id, ClientScenarioContext ctx) {
            super(Component.literal("TrackedScreen_" + id));
            this.id = id;
            this.ctx = ctx;
        }

        @Override
        protected void init() {
            this.initCalls++;
        }

        @Override
        public void removed() {
            this.removedCalls++;
            super.removed();
        }
    }

    // =========================================================================
    // C18: TitleScreen#m_88315_ (render) Forge branding / renderMainMenu / update indicator
    // =========================================================================
    private static void runC18TitleScreenRender(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        TitleScreen title = new TitleScreen();
        mc.setScreen(title);
        try {
            for (Field f : TitleScreen.class.getDeclaredFields()) {
                if (f.getType() == net.minecraft.client.gui.components.SplashRenderer.class) {
                    f.setAccessible(true);
                    f.set(title, null);
                }
            }
            int w = Math.max(320, mc.getWindow().getGuiScaledWidth());
            int h = Math.max(180, mc.getWindow().getGuiScaledHeight());
            renderInOffscreenOrtho(mc, w, h, 0.05f, 0.08f, 0.12f, gg ->
                    title.render(gg, 0, 0, 0.0f),
                    target -> ctx.recordScreenshot("title_screen_render", target, "c18_title_render"));
            JsonObject d = new JsonObject();
            d.addProperty("forgeStatusLine", net.minecraftforge.client.ForgeHooksClient.forgeStatusLine);
            d.addProperty("titleWidth", title.width);
            d.addProperty("titleHeight", title.height);
            ctx.recordScreen("TitleScreen.render", d);
        } finally {
            mc.setScreen(null);
        }
    }

    // =========================================================================
    // C19: AbstractContainerScreen#m_280072_ (renderTooltip) item stack in tooltip events
    // =========================================================================
    private static void runC19ContainerTooltip(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        Consumer<RenderTooltipEvent.Pre> onPre = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("event", "Pre");
            d.addProperty("stack", ev.getItemStack().isEmpty() ? "empty" : ev.getItemStack().getItem().toString());
            d.addProperty("x", ev.getX());
            d.addProperty("y", ev.getY());
            ctx.recordEvent("RenderTooltipEvent.Pre", d);
        };
        Consumer<RenderTooltipEvent.Color> onColor = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("event", "Color");
            d.addProperty("stack", ev.getItemStack().isEmpty() ? "empty" : ev.getItemStack().getItem().toString());
            d.addProperty("x", ev.getX());
            d.addProperty("y", ev.getY());
            ctx.recordEvent("RenderTooltipEvent.Color", d);
        };
        MinecraftForge.EVENT_BUS.addListener(onPre);
        MinecraftForge.EVENT_BUS.addListener(onColor);
        try {
            TooltipContainerScreen screen = new TooltipContainerScreen(mc.player.getInventory(), ctx);
            mc.setScreen(screen);
            screen.hoverFirstSlot();
            renderInOffscreenOrtho(mc, 320, 200, 0.10f, 0.12f, 0.14f,
                    gg -> screen.renderTooltipForTest(gg, 40, 30),
                    target -> ctx.recordScreenshot("container_tooltip", target, "c19_container_tooltip"));
            JsonObject d = new JsonObject();
            d.addProperty("hoveredHasItem", screen.hoveredHasItem());
            ctx.recordScreen("AbstractContainerScreen.renderTooltip", d);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onPre);
            MinecraftForge.EVENT_BUS.unregister(onColor);
            mc.setScreen(null);
        }
    }

    private static final class TooltipContainerMenu extends AbstractContainerMenu {
        TooltipContainerMenu() {
            super(null, 1);
            SimpleContainer inv = new SimpleContainer(1);
            inv.setItem(0, new ItemStack(Items.DIAMOND, 3));
            this.addSlot(new Slot(inv, 0, 40, 40));
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }

    private static final class TooltipContainerScreen extends AbstractContainerScreen<TooltipContainerMenu> {
        private final ClientScenarioContext ctx;

        TooltipContainerScreen(Inventory playerInv, ClientScenarioContext ctx) {
            super(new TooltipContainerMenu(), playerInv, Component.literal("TooltipContainer"));
            this.ctx = ctx;
        }

        void hoverFirstSlot() {
            this.hoveredSlot = this.menu.slots.get(0);
        }

        boolean hoveredHasItem() {
            return this.hoveredSlot != null && this.hoveredSlot.hasItem();
        }

        void renderTooltipForTest(GuiGraphics gg, int mouseX, int mouseY) {
            this.renderTooltip(gg, mouseX, mouseY);
        }

        @Override
        protected void renderBg(GuiGraphics gg, float partialTick, int mouseX, int mouseY) {
        }
    }

    // =========================================================================
    // C20: EffectRenderingInventoryScreen#m_280113_ (renderEffects) event + hidden filter
    // =========================================================================
    private static void runC20EffectRender(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        List<MobEffectInstance> saved = new ArrayList<>();
        for (MobEffectInstance i : mc.player.getActiveEffects()) {
            saved.add(new MobEffectInstance(i.getEffect(), i.getDuration(), i.getAmplifier(),
                    i.isAmbient(), i.isVisible(), i.showIcon()));
        }
        for (MobEffectInstance i : new ArrayList<>(mc.player.getActiveEffects())) {
            mc.player.removeEffect(i.getEffect());
        }
        mc.player.addEffect(new MobEffectInstance(HIDDEN_TEST_EFFECT.get(), 600, 0, false, true));
        mc.player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 600, 0, false, true));

        final String[] mode = {"normal"};
        Consumer<ScreenEvent.RenderInventoryMobEffects> onEvent = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("mode", mode[0]);
            d.addProperty("screen", ev.getScreen() instanceof EffectInventoryScreen ? "EffectInventoryScreen"
                    : ev.getScreen().getClass().getSimpleName());
            d.addProperty("availableSpace", ev.getAvailableSpace());
            d.addProperty("compactIn", ev.isCompact());
            d.addProperty("offsetIn", ev.getHorizontalOffset());
            if ("compact_offset".equals(mode[0])) {
                ev.setCompact(!ev.isCompact());
                ev.addHorizontalOffset(30);
            } else if ("cancel".equals(mode[0])) {
                ev.setCanceled(true);
            }
            d.addProperty("compactOut", ev.isCompact());
            d.addProperty("offsetOut", ev.getHorizontalOffset());
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("ScreenEvent.RenderInventoryMobEffects", d);
        };

        MinecraftForge.EVENT_BUS.addListener(onEvent);
        try {
            EffectInventoryScreen screen = new EffectInventoryScreen(mc.player.getInventory(), ctx);
            mc.setScreen(screen);
            for (String m : List.of("normal", "compact_offset", "cancel")) {
                mode[0] = m;
                final String shot = "c20_effects_" + m;
                renderInOffscreenOrtho(mc, 360, 260, 0.12f, 0.14f, 0.16f,
                        gg -> screen.renderEffectsForTest(gg, 12, 12),
                        target -> ctx.recordScreenshot("effects_" + m, target, shot));
            }
            JsonObject d = new JsonObject();
            d.addProperty("activeEffects", mc.player.getActiveEffects().size());
            ctx.recordScreen("EffectRenderingInventoryScreen.renderEffects", d);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onEvent);
            mc.setScreen(null);
            for (MobEffectInstance i : new ArrayList<>(mc.player.getActiveEffects())) {
                mc.player.removeEffect(i.getEffect());
            }
            for (MobEffectInstance i : saved) {
                mc.player.addEffect(i);
            }
        }
    }

    private static final class EffectInventoryScreen extends EffectRenderingInventoryScreen<TooltipContainerMenu> {
        private final ClientScenarioContext ctx;

        EffectInventoryScreen(Inventory playerInv, ClientScenarioContext ctx) {
            super(new TooltipContainerMenu(), playerInv, Component.literal("EffectInventory"));
            this.ctx = ctx;
        }

        void renderEffectsForTest(GuiGraphics gg, int mouseX, int mouseY) {
            this.width = 360;
            this.height = 260;
            this.leftPos = 0;
            this.topPos = 0;
            try {
                java.lang.reflect.Method m = null;
                for (String name : List.of("renderEffects", "m_280113_", "method_2477")) {
                    try {
                        m = EffectRenderingInventoryScreen.class.getDeclaredMethod(
                                name, GuiGraphics.class, int.class, int.class);
                        break;
                    } catch (NoSuchMethodException ignored) {
                    }
                }
                if (m == null) {
                    throw new IllegalStateException("EffectRenderingInventoryScreen.renderEffects not found");
                }
                m.setAccessible(true);
                m.invoke(this, gg, mouseX, mouseY);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("renderEffects invocation failed", e);
            }
        }

        @Override
        protected void renderBg(GuiGraphics gg, float partialTick, int mouseX, int mouseY) {
        }
    }

    private static final class HiddenTestEffect extends MobEffect {
        HiddenTestEffect() {
            super(MobEffectCategory.BENEFICIAL, 0x123456);
        }

        @Override
        public void initializeClient(Consumer<IClientMobEffectExtensions> consumer) {
            consumer.accept(new IClientMobEffectExtensions() {
                @Override
                public boolean isVisibleInInventory(MobEffectInstance instance) {
                    return false;
                }
            });
        }
    }

    // =========================================================================
    // C21: EffectInstance#<init> / #getOrCreate namespace-aware shader resource paths
    // =========================================================================
    private static void runC21ShaderProgram(Minecraft mc, ClientScenarioContext ctx) {
        try {
            new EffectInstance(mc.getResourceManager(), "arty_test:missing");
            JsonObject d = new JsonObject();
            d.addProperty("probe", "ctor");
            d.addProperty("outcome", "ok");
            ctx.recordEvent("EffectInstance.ctor", d);
        } catch (Throwable t) {
            JsonObject d = new JsonObject();
            d.addProperty("probe", "ctor");
            d.addProperty("exception", t.getClass().getName());
            d.addProperty("message", String.valueOf(t.getMessage()));
            ctx.recordEvent("EffectInstance.ctor", d);
        }
        try {
            EffectInstance.getOrCreate(mc.getResourceManager(), Program.Type.VERTEX, "arty_test:missing");
            JsonObject d = new JsonObject();
            d.addProperty("probe", "getOrCreate");
            d.addProperty("outcome", "ok");
            ctx.recordEvent("EffectInstance.getOrCreate", d);
        } catch (Throwable t) {
            JsonObject d = new JsonObject();
            d.addProperty("probe", "getOrCreate");
            d.addProperty("exception", t.getClass().getName());
            d.addProperty("message", String.valueOf(t.getMessage()));
            ctx.recordEvent("EffectInstance.getOrCreate", d);
        }
    }

    // =========================================================================
    // C22: Minecraft#createUserApiService dev token "0" short-circuit
    // =========================================================================
    private static void runC22CreateUserApi(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        User user = new User("Dev", "00000000-0000-0000-0000-000000000000", "0",
                Optional.empty(), Optional.empty(), User.Type.values()[0]);
        GameConfig.UserData userData = new GameConfig.UserData(
                user, new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY);
        GameConfig config = new GameConfig(userData, null, null, null, null);
        AtomicBoolean authCalled = new AtomicBoolean(false);
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY) {
            @Override
            public UserApiService createUserApiService(String accessToken) throws AuthenticationException {
                authCalled.set(true);
                throw new AuthenticationException("fake auth failure");
            }
        };
        java.lang.reflect.Method m = null;
        for (String name : List.of("createUserApiService", "m_193585_", "method_31382")) {
            try {
                m = Minecraft.class.getDeclaredMethod(name,
                        YggdrasilAuthenticationService.class, GameConfig.class);
                break;
            } catch (NoSuchMethodException ignored) {
            }
        }
        if (m == null) {
            throw new IllegalStateException("Minecraft.createUserApiService not found");
        }
        m.setAccessible(true);
        Object result;
        try {
            result = m.invoke(mc, auth, config);
        } catch (java.lang.reflect.InvocationTargetException ite) {
            throw new IllegalStateException("createUserApiService threw", ite.getCause());
        }
        JsonObject d = new JsonObject();
        d.addProperty("authCalled", authCalled.get());
        d.addProperty("resultOffline", result == UserApiService.OFFLINE);
        ctx.recordEvent("Minecraft.createUserApiService", d);
    }

    // =========================================================================
    // C23: FishingHookRenderer#render (m_7392_) ToolActions.FISHING_ROD_CAST
    // =========================================================================
    private static void runC23FishingHookRender(Minecraft mc, ClientScenarioContext ctx) {
        ItemStack original = mc.player.getMainHandItem().copy();
        mc.player.setPos(0.5, -60.0, 0.5);
        mc.player.setYRot(0.0f);
        mc.player.setXRot(0.0f);
        mc.player.yRotO = 0.0f;
        mc.player.xRotO = 0.0f;
        try {
            FishingHook hook = new FishingHook(mc.player, mc.level, 0, 0);
            hook.setPos(2.5, -59.0, 2.5);
            FishingHookRenderer renderer = (FishingHookRenderer) mc.getEntityRenderDispatcher().getRenderer(hook);
            for (String mode : List.of("custom_action_item", "vanilla_fishing_rod")) {
                mc.player.setItemSlot(EquipmentSlot.MAINHAND,
                        "custom_action_item".equals(mode)
                                ? new ItemStack(FISHING_ACTION_ITEM.get())
                                : new ItemStack(Items.FISHING_ROD));
                List<String> vertices = new ArrayList<>();
                MultiBufferSource buffer = new MultiBufferSource() {
                    @Override
                    public VertexConsumer getBuffer(RenderType rt) {
                        return new VertexConsumer() {
                            double x, y, z;
                            @Override public VertexConsumer vertex(double px, double py, double pz) {
                                this.x = px; this.y = py; this.z = pz; return this;
                            }
                            @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
                            @Override public VertexConsumer uv(float u, float v) { return this; }
                            @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
                            @Override public VertexConsumer uv2(int u, int v) { return this; }
                            @Override public VertexConsumer normal(float nx, float ny, float nz) { return this; }
                            @Override public void endVertex() {
                                vertices.add(String.format(Locale.ROOT, "%.2f,%.2f,%.2f", x, y, z));
                            }
                            @Override public void defaultColor(int r, int g, int b, int a) { }
                            @Override public void unsetDefaultColor() { }
                        };
                    }
                };
                renderer.render(hook, 0.0f, 0.0f, new PoseStack(), buffer, 15728880);
                JsonObject d = new JsonObject();
                d.addProperty("mode", mode);
                d.addProperty("vertexCount", vertices.size());
                d.addProperty("vertices", String.join(";", vertices));
                ctx.recordRenderHook("FishingHookRenderer.render", d);
            }
        } finally {
            mc.player.setItemSlot(EquipmentSlot.MAINHAND, original);
        }
    }

    // =========================================================================
    // C24: LevelRenderer#getLightColor (m_109537_) Forge state-aware light emission
    // =========================================================================
    private static void runC24LightColor(Minecraft mc, ClientScenarioContext ctx) {
        BlockPos pos = new BlockPos(0, -59, 2);
        BlockState original = mc.level.getBlockState(pos);
        try {
            mc.level.setBlock(pos, CUSTOM_LIGHT_BLOCK.get().defaultBlockState(), 3);
            BlockState state = mc.level.getBlockState(pos);
            int light = LevelRenderer.getLightColor(mc.level, state, pos);
            JsonObject d = new JsonObject();
            d.addProperty("block", state.getBlock().toString());
            d.addProperty("light", light);
            d.addProperty("blockLight", light & 0xFFFF);
            d.addProperty("skyLight", (light >> 20) & 0xFFFF);
            ctx.recordReturn("LevelRenderer.getLightColor", d);
        } finally {
            mc.level.setBlock(pos, original, 3);
        }
    }

    // =========================================================================
    // C25: ShaderInstance$1#<init> captured val$ fields parity
    // =========================================================================
    private static void runC25ShaderInnerCtor(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        Class<?> inner = null;
        try {
            Class<?> byName = Class.forName(ShaderInstance.class.getName() + "$1");
            if (com.mojang.blaze3d.preprocessor.GlslPreprocessor.class.isAssignableFrom(byName)) {
                inner = byName;
            }
        } catch (ClassNotFoundException ignored) {
        }
        if (inner == null) {
            for (Class<?> c : ShaderInstance.class.getDeclaredClasses()) {
                if (com.mojang.blaze3d.preprocessor.GlslPreprocessor.class.isAssignableFrom(c)) {
                    inner = c;
                    break;
                }
            }
        }
        if (inner == null) {
            throw new IllegalStateException("ShaderInstance anonymous GlslPreprocessor class not found");
        }
        java.lang.reflect.Constructor<?> ctor = inner.getDeclaredConstructor(String.class, ResourceProvider.class);
        ctor.setAccessible(true);
        ResourceProvider provider = loc -> Optional.empty();
        Object instance = ctor.newInstance("shaders/core/test.vsh", provider);
        String expectedString = "shaders/core/test.vsh";
        String capturedString = null;
        boolean capturedProvider = false;
        for (Field field : inner.getDeclaredFields()) {
            field.setAccessible(true);
            Object value = field.get(instance);
            if (field.getType() == String.class && expectedString.equals(value)) {
                capturedString = (String) value;
            } else if (ResourceProvider.class.isAssignableFrom(field.getType()) && value == provider) {
                capturedProvider = true;
            }
        }
        JsonObject d = new JsonObject();
        d.addProperty("capturedString", String.valueOf(capturedString));
        d.addProperty("capturedProvider", capturedProvider);
        ctx.recordEvent("ShaderInstance$1.<init>", d);
    }

    // =========================================================================
    // C26: WorldOpenFlows#doLoadLevel (m_233145_) extra save data / ModMismatchEvent
    // =========================================================================
    private static final class C26WorldOpenFlowsTask implements ScenarioTask {
        private static final String GHOST_MOD_ID = "artynis_verifier_ghost";
        private final String worldName;
        private int state = 0;
        private int waitTicks = 0;
        private Path levelDatPath;
        private byte[] originalLevelDat;
        private boolean restoreNeeded = false;

        C26WorldOpenFlowsTask(String worldName) {
            this.worldName = worldName;
        }

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (state == 0) {
                lastModMismatch.set(null);
                captureModMismatch.set(true);
                mc.level.disconnect();
                mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Verifier c26 world exit")));
                mc.setScreen(new TitleScreen());
                waitTicks = 0;
                state = 1;
                return false;
            }
            if (state == 1) {
                waitTicks++;
                if (mc.level != null || mc.getSingleplayerServer() != null) {
                    return waitTicks > 100;
                }
                levelDatPath = mc.gameDirectory.toPath().resolve("saves").resolve(worldName).resolve("level.dat");
                if (!Files.isRegularFile(levelDatPath)) {
                    throw new IllegalStateException("level.dat missing: " + levelDatPath);
                }
                originalLevelDat = Files.readAllBytes(levelDatPath);
                restoreNeeded = true;
                CompoundTag root = NbtIo.readCompressed(levelDatPath.toFile());
                CompoundTag fml = root.getCompound("fml");
                ListTag mods = new ListTag();
                CompoundTag ghost = new CompoundTag();
                ghost.putString("ModId", GHOST_MOD_ID);
                ghost.putString("ModVersion", "0.0.1");
                mods.add(ghost);
                fml.put("LoadingModList", mods);
                root.put("fml", fml);
                NbtIo.writeCompressed(root, levelDatPath.toFile());
                mc.createWorldOpenFlows().loadLevel(new TitleScreen(), worldName);
                waitTicks = 0;
                state = 2;
                return false;
            }
            if (state == 2) {
                waitTicks++;
                if (mc.level == null || mc.player == null || mc.getConnection() == null || mc.screen != null) {
                    return waitTicks > 200;
                }
                stabilizeWorldAndPlayer(mc);
                waitTicks = 0;
                state = 3;
                return false;
            }
            if (state == 3) {
                waitTicks++;
                if (waitTicks < 2) {
                    return false;
                }
                ModMismatchEvent ev = lastModMismatch.get();
                JsonObject d = new JsonObject();
                d.addProperty("eventFired", ev != null);
                if (ev != null) {
                    d.addProperty("ghostPresent", ev.getVersionDifference(GHOST_MOD_ID).isPresent());
                    d.addProperty("ghostMissing", ev.getCurrentVersion(GHOST_MOD_ID) == null);
                    d.addProperty("resolved", ev.wasResolved(GHOST_MOD_ID));
                }
                d.addProperty("inWorldAfterReload", mc.level != null && mc.player != null);
                ctx.recordEvent("WorldOpenFlows.doLoadLevel", d);
                restoreLevelDat();
                captureModMismatch.set(false);
                state = 4;
                return true;
            }
            return true;
        }

        private void restoreLevelDat() {
            if (restoreNeeded && levelDatPath != null && originalLevelDat != null) {
                try {
                    Files.write(levelDatPath, originalLevelDat);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                restoreNeeded = false;
            }
        }

        @Override
        public void cleanup(Minecraft mc) {
            captureModMismatch.set(false);
            restoreLevelDat();
        }
    }

    // =========================================================================
    // C27: LocalPlayer#aiStep (m_8107_) MovementInputUpdateEvent parity
    // =========================================================================
    private static final class C27LocalPlayerAiStepTask implements ScenarioTask {
        private int state = 0;
        private int waitTicks = 0;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) {
            if (state == 0) {
                if (mc.player == null) {
                    return true;
                }
                mc.player.input.forwardImpulse = 0.0f;
                mc.player.input.leftImpulse = 0.0f;
                mc.player.input.jumping = false;
                mc.player.input.shiftKeyDown = false;
                movementInputSeen.set(false);
                lastMovementInputEvent.set(null);
                captureMovementInput.set(true);
                waitTicks = 0;
                state = 1;
                return false;
            }
            if (state == 1) {
                waitTicks++;
                if (!movementInputSeen.get() && waitTicks < 10) {
                    return false;
                }
                JsonObject d = new JsonObject();
                d.addProperty("eventFired", movementInputSeen.get());
                JsonObject snap = lastMovementInputEvent.get();
                if (snap != null) {
                    d.add("input", snap);
                }
                ctx.recordEvent("LocalPlayer.aiStep", d);
                captureMovementInput.set(false);
                state = 2;
                return true;
            }
            return true;
        }

        @Override
        public void cleanup(Minecraft mc) {
            captureMovementInput.set(false);
        }
    }

    // =========================================================================
    // C05: net.minecraft.client.gui.GuiGraphics#m_280497_ (renderTooltipInternal)
    // =========================================================================
    private static void runC05TooltipEvents(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        final String[] mode = {"modify"};
        Font customFont = new Font(rl -> null, false);
        activeTooltipExpectedCustomFont = customFont;
        activeTooltipComponentObserver = d -> {
            d.addProperty("mode", mode[0]);
            ctx.recordRenderHook("ClientTooltipComponent.call", d);
        };

        Consumer<RenderTooltipEvent.Pre> onPre = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("mode", mode[0]);
            d.addProperty("xIn", ev.getX());
            d.addProperty("yIn", ev.getY());
            d.addProperty("stack", ev.getItemStack().getItem().toString());
            d.addProperty("compCount", ev.getComponents().size());
            if ("modify".equals(mode[0])) {
                ev.setX(45);
                ev.setY(35);
                ev.setFont(customFont);
            } else if ("cancel".equals(mode[0])) {
                ev.setCanceled(true);
            }
            d.addProperty("xOut", ev.getX());
            d.addProperty("yOut", ev.getY());
            d.addProperty("customFontSet", ev.getFont() == customFont);
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("RenderTooltipEvent.Pre", d);
        };
        Consumer<RenderTooltipEvent.Color> onColor = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("mode", mode[0]);
            d.addProperty("x", ev.getX());
            d.addProperty("y", ev.getY());
            d.addProperty("bgStartIn", Integer.toHexString(ev.getBackgroundStart()));
            ev.setBackgroundStart(0xF0CC1122);
            ev.setBackgroundEnd(0xF011AA33);
            ev.setBorderStart(0xF0FFEE00);
            ev.setBorderEnd(0xF000CCFF);
            d.addProperty("bgStartOut", Integer.toHexString(ev.getBackgroundStart()));
            d.addProperty("borderEndOut", Integer.toHexString(ev.getBorderEnd()));
            ctx.recordEvent("RenderTooltipEvent.Color", d);
        };

        MinecraftForge.EVENT_BUS.addListener(onPre);
        MinecraftForge.EVENT_BUS.addListener(onColor);
        try {
            // 1. Modify x, y, font, and tooltip colors + screenshot verification
            mode[0] = "modify";
            renderInOffscreenOrtho(mc, 160, 120, 0.15f, 0.20f, 0.25f, gg ->
                    gg.renderComponentTooltipFromElements(mc.font,
                            List.of(Either.right(new TestTooltipData(60, 24))),
                            10, 10, new ItemStack(Items.DIAMOND)),
                    target -> ctx.recordScreenshot("tooltip_modified_colors", target, "c05_tooltip_modified"));

            // 2. Cancel RenderTooltipEvent.Pre -> Color event & component render skipped, frame stays clear
            mode[0] = "cancel";
            renderInOffscreenOrtho(mc, 160, 120, 0.15f, 0.20f, 0.25f, gg ->
                    gg.renderComponentTooltipFromElements(mc.font,
                            List.of(Either.right(new TestTooltipData(60, 24))),
                            10, 10, new ItemStack(Items.DIAMOND)),
                    target -> ctx.recordScreenshot("tooltip_canceled", target, "c05_tooltip_canceled"));
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onPre);
            MinecraftForge.EVENT_BUS.unregister(onColor);
            activeTooltipComponentObserver = null;
            activeTooltipExpectedCustomFont = null;
        }
    }

    public record TestTooltipData(int width, int height) implements TooltipComponent {
    }

    private static final class TestClientTooltipComponent implements ClientTooltipComponent {
        private final TestTooltipData data;

        TestClientTooltipComponent(TestTooltipData data) {
            this.data = data;
        }

        @Override
        public int getHeight() {
            return data.height();
        }

        @Override
        public int getWidth(Font font) {
            Consumer<JsonObject> obs = activeTooltipComponentObserver;
            if (obs != null) {
                JsonObject d = new JsonObject();
                d.addProperty("stage", "getWidth");
                d.addProperty("isCustomFont", font == activeTooltipExpectedCustomFont);
                obs.accept(d);
            }
            return data.width();
        }

        @Override
        public void renderText(Font font, int x, int y, Matrix4f matrix, MultiBufferSource.BufferSource buf) {
            Consumer<JsonObject> obs = activeTooltipComponentObserver;
            if (obs != null) {
                JsonObject d = new JsonObject();
                d.addProperty("stage", "renderText");
                d.addProperty("x", x);
                d.addProperty("y", y);
                d.addProperty("isCustomFont", font == activeTooltipExpectedCustomFont);
                obs.accept(d);
            }
        }

        @Override
        public void renderImage(Font font, int x, int y, GuiGraphics gg) {
            Consumer<JsonObject> obs = activeTooltipComponentObserver;
            if (obs != null) {
                JsonObject d = new JsonObject();
                d.addProperty("stage", "renderImage");
                d.addProperty("x", x);
                d.addProperty("y", y);
                d.addProperty("isCustomFont", font == activeTooltipExpectedCustomFont);
                obs.accept(d);
            }
        }
    }

    // =========================================================================
    // C06: net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil#m_280205_ / renderTooltipBackground
    // =========================================================================
    private static void runC06TooltipRenderColor(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        // 1. High-contrast semi-transparent gradient colors exercising all 6 background/border draw calls
        renderInOffscreenOrtho(mc, 160, 120, 0.50f, 0.50f, 0.50f, gg ->
                TooltipRenderUtil.renderTooltipBackground(gg, 20, 20, 100, 60, 400,
                        0xC0FF2020, 0xC020FF20, 0xE02040FF, 0xE0FFFF00),
                target -> ctx.recordScreenshot("tooltip_gradient_custom", target, "c06_tooltip_gradient"));

        // 2. Vanilla 6-arg overload delegating to 10-arg renderTooltipBackground
        renderInOffscreenOrtho(mc, 160, 120, 0.50f, 0.50f, 0.50f, gg ->
                TooltipRenderUtil.renderTooltipBackground(gg, 20, 20, 100, 60, 400),
                target -> ctx.recordScreenshot("tooltip_default_6arg", target, "c06_tooltip_default"));
    }

    // =========================================================================
    // C07: net.minecraft.client.gui.components.DebugScreenOverlay#m_94078_ (getSystemInformation)
    // =========================================================================
    private static void runC07HudDebugOverlay(Minecraft mc, ClientScenarioContext ctx) {
        Entity origPick = mc.crosshairPickEntity;
        try {
            SpyDebugOverlay overlay = new SpyDebugOverlay(mc);
            GuiGraphics gg = new GuiGraphics(mc, mc.renderBuffers().bufferSource());

            // 1. Targeted Skeleton (belongs to #minecraft:skeletons entity type tag)
            Skeleton skel = EntityType.SKELETON.create(mc.level);
            mc.crosshairPickEntity = skel;
            overlay.render(gg);
            recordTargetedDebugLines(ctx, "skeleton", overlay.capturedSystemInfo);

            // 2. Targeted Pig (no vanilla entity tags)
            Pig pig = EntityType.PIG.create(mc.level);
            mc.crosshairPickEntity = pig;
            overlay.render(gg);
            recordTargetedDebugLines(ctx, "pig", overlay.capturedSystemInfo);

            // 3. No targeted entity
            mc.crosshairPickEntity = null;
            overlay.render(gg);
            recordTargetedDebugLines(ctx, "none", overlay.capturedSystemInfo);
        } finally {
            mc.crosshairPickEntity = origPick;
        }
    }

    private static void recordTargetedDebugLines(ClientScenarioContext ctx, String targetCase, List<String> lines) {
        int startIdx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("Targeted Entity")) {
                startIdx = i;
                break;
            }
        }
        JsonObject d = new JsonObject();
        d.addProperty("case", targetCase);
        d.addProperty("hasTargetedSection", startIdx >= 0);
        String entityLine = "";
        List<String> tagLines = new ArrayList<>();
        if (startIdx >= 0) {
            if (startIdx + 1 < lines.size()) {
                entityLine = lines.get(startIdx + 1);
            }
            for (int i = startIdx + 2; i < lines.size(); i++) {
                String s = lines.get(i);
                if (s.startsWith("#")) {
                    tagLines.add(s);
                }
            }
        }
        Collections.sort(tagLines);
        d.addProperty("entityId", entityLine);
        JsonArray tagsArr = new JsonArray();
        for (String t : tagLines) {
            tagsArr.add(t);
        }
        d.add("tags", tagsArr);
        ctx.recordRenderHook("DebugScreenOverlay.targetedEntity", d);
    }

    private static final class SpyDebugOverlay extends DebugScreenOverlay {
        List<String> capturedSystemInfo = List.of();

        SpyDebugOverlay(Minecraft mc) {
            super(mc);
        }

        @Override
        protected void drawGameInformation(GuiGraphics gg) {
        }

        @Override
        protected void drawSystemInformation(GuiGraphics gg) {
            this.capturedSystemInfo = this.getSystemInformation();
        }
    }

    // =========================================================================
    // C08: net.minecraft.client.color.block.BlockColors#m_92574_ / m_92577_ / m_92582_ / m_92589_
    // =========================================================================
    private static void runC08BlockColors(Minecraft mc, ClientScenarioContext ctx) {
        BlockState testState = TestMod.TEST_BREAK_BLOCK.get().defaultBlockState();
        BlockState entityState = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();

        // 2. Also verify live Minecraft BlockColors initialized at startup via RegisterColorHandlersEvent.Block
        BlockColors live = mc.getBlockColors();
        JsonObject d1 = new JsonObject();
        d1.addProperty("startupEventFired", blockColorsEventCount.get() >= 1);
        d1.addProperty("liveTint0", live.getColor(testState, mc.level, BlockPos.ZERO, 0));
        d1.addProperty("liveTint2", live.getColor(testState, mc.level, BlockPos.ZERO, 2));
        d1.addProperty("live3Arg", live.getColor(testState, mc.level, BlockPos.ZERO));
        d1.addProperty("unregisteredBlockColor", live.getColor(entityState, mc.level, BlockPos.ZERO, 0));
        ctx.recordReturn("BlockColors.live", d1);

        // 4. Live Minecraft ItemColors initialized at startup via RegisterColorHandlersEvent.Item
        ItemStack breakStack = new ItemStack(TestMod.TEST_BREAK_BLOCK_ITEM.get());
        ItemStack entityStack = new ItemStack(TestMod.TEST_ENTITY_BLOCK_ITEM.get());
        ItemColors liveItems = mc.getItemColors();
        JsonObject d4 = new JsonObject();
        d4.addProperty("startupEventFired", itemColorsEventCount.get() >= 1);
        d4.addProperty("liveItemTint0", liveItems.getColor(breakStack, 0));
        d4.addProperty("liveItemTint2", liveItems.getColor(breakStack, 2));
        d4.addProperty("unregisteredItemColor", liveItems.getColor(entityStack, 0));
        ctx.recordReturn("ItemColors.live", d4);
    }

    // =========================================================================
    // C09: net.minecraft.client.resources.model.ModelBakery$ModelBakerImpl#m_245240_ + ModelBakery.<init>
    //      (also exercises programmatic resource pack switching & reloading)
    // =========================================================================
    private static final class C09ModelBakeryTask implements ScenarioTask {
        private int state = 0;
        private Path packDir;
        private List<String> origSelected;
        private int regAddBefore;
        private int modBakeBefore;
        private int bakeCompBefore;
        private CompletableFuture<Void> reloadFuture;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (state == 0) {
                // Create programmatic resource pack and select it
                packDir = mc.gameDirectory.toPath().resolve("resourcepacks").resolve("rotcennoc_verifier_pack");
                Files.createDirectories(packDir.resolve("assets/minecraft/lang"));
                Files.writeString(packDir.resolve("pack.mcmeta"),
                        "{\"pack\":{\"pack_format\":15,\"description\":\"Verifier Test Pack\"}}\n",
                        StandardCharsets.UTF_8);
                Files.writeString(packDir.resolve("assets/minecraft/lang/en_us.json"),
                        "{\"rotcennoc.verifier.pack_probe\":\"verifier_pack_loaded\"}\n",
                        StandardCharsets.UTF_8);

                PackRepository repo = mc.getResourcePackRepository();
                repo.reload();
                origSelected = List.copyOf(repo.getSelectedIds());
                String packId = "file/rotcennoc_verifier_pack";
                List<String> nextSelected = new ArrayList<>(origSelected);
                if (!nextSelected.contains(packId)) {
                    nextSelected.add(packId);
                }
                repo.setSelected(nextSelected);

                regAddBefore = registerAdditionalCount.get();
                modBakeBefore = modifyBakingResultCount.get();
                bakeCompBefore = bakingCompletedCount.get();
                activeReloadStitchedAtlases.clear();

                reloadFuture = mc.reloadResourcePacks();
                state = 1;
                return false;
            }

            if (state == 1) {
                if (reloadFuture != null && (!reloadFuture.isDone() || mc.getOverlay() != null)) {
                    return false;
                }
                // Record resource pack reload + model/texture registration observations
                JsonObject reloadObs = new JsonObject();
                reloadObs.addProperty("packTranslation", I18n.get("rotcennoc.verifier.pack_probe"));
                reloadObs.addProperty("registerAdditionalDelta", registerAdditionalCount.get() - regAddBefore);
                reloadObs.addProperty("modifyBakingResultDelta", modifyBakingResultCount.get() - modBakeBefore);
                reloadObs.addProperty("bakingCompletedDelta", bakingCompletedCount.get() - bakeCompBefore);
                reloadObs.addProperty("modifySawAdditional", lastModifySawAdditional.get());
                reloadObs.addProperty("completeSawAdditional", lastCompleteSawAdditional.get());

                BakedModel missing = mc.getModelManager().getMissingModel();
                BakedModel additional = mc.getModelManager().getModel(ADDITIONAL_MODEL_LOC);
                reloadObs.addProperty("additionalModelLoaded", additional != null && additional != missing);

                TextureAtlas blockAtlas = mc.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
                Set<ResourceLocation> locs = blockAtlas.getTextureLocations();
                reloadObs.addProperty("atlasHasDiamondBlock", locs.contains(new ResourceLocation("minecraft", "block/diamond_block")));
                reloadObs.addProperty("atlasHasDiamondItem", locs.contains(new ResourceLocation("minecraft", "item/diamond")));
                reloadObs.addProperty("blocksAtlasStitched",
                        activeReloadStitchedAtlases.contains(TextureAtlas.LOCATION_BLOCKS.toString()));
                JsonArray atlases = new JsonArray();
                for (String a : activeReloadStitchedAtlases) {
                    atlases.add(a);
                }
                reloadObs.add("stitchedAtlases", atlases);
                ctx.recordModel("ModelBakery.resourcePackReload", reloadObs);

                // Exercise ModelBakery$ModelBakerImpl.bake(loc, state, customSprites) & 2-arg bake(loc, state)
                runModelBakerImplChecks(mc, ctx);

                // Restore original resource packs
                PackRepository repo = mc.getResourcePackRepository();
                repo.setSelected(origSelected);
                reloadFuture = mc.reloadResourcePacks();
                state = 2;
                return false;
            }

            if (state == 2) {
                if (reloadFuture != null && (!reloadFuture.isDone() || mc.getOverlay() != null)) {
                    return false;
                }
                JsonObject restored = new JsonObject();
                restored.addProperty("packTranslationAfterRestore", I18n.get("rotcennoc.verifier.pack_probe"));
                ctx.recordModel("ModelBakery.resourcePackRestored", restored);
                cleanupPackDir();
                state = 3;
                return true;
            }
            return true;
        }

        private void runModelBakerImplChecks(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            ModelBakery bakery = mc.getModelManager().getModelBakery();
            Function<ResourceLocation, TextureAtlasSprite> blockAtlas =
                    mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            TextureAtlasSprite stoneSprite = blockAtlas.apply(new ResourceLocation("minecraft", "block/stone"));
            TextureAtlasSprite emeraldSprite = blockAtlas.apply(new ResourceLocation("minecraft", "block/emerald_block"));

            AtomicInteger defaultCalls = new AtomicInteger(0);
            AtomicInteger customCalls = new AtomicInteger(0);
            BiFunction<ResourceLocation, Material, TextureAtlasSprite> defaultBiGetter = (rl, mat) -> {
                defaultCalls.incrementAndGet();
                return stoneSprite;
            };
            Function<Material, TextureAtlasSprite> customGetter = mat -> {
                customCalls.incrementAndGet();
                return emeraldSprite;
            };

            Class<?> implCls = Class.forName("net.minecraft.client.resources.model.ModelBakery$ModelBakerImpl");
            Constructor<?> ctor = implCls.getDeclaredConstructor(
                    ModelBakery.class, BiFunction.class, ResourceLocation.class);
            ctor.setAccessible(true);
            ModelBaker baker = (ModelBaker) ctor.newInstance(
                    bakery, defaultBiGetter, new ResourceLocation("minecraft", "block/stone"));

            // 1. GENERATION_MARKER item model with custom spriteGetter
            ModelState state1 = uniqueModelState(0.125f);
            defaultCalls.set(0);
            customCalls.set(0);
            BakedModel itemBaked = baker.bake(new ResourceLocation("minecraft", "item/diamond"), state1, customGetter);
            JsonObject dItem = new JsonObject();
            dItem.addProperty("case", "generated_item_custom_sprites");
            dItem.addProperty("bakedNonNull", itemBaked != null);
            dItem.addProperty("isGui3d", itemBaked != null && itemBaked.isGui3d());
            dItem.addProperty("usesBlockLight", itemBaked != null && itemBaked.usesBlockLight());
            dItem.addProperty("useAmbientOcclusion", itemBaked != null && itemBaked.useAmbientOcclusion());
            dItem.addProperty("defaultGetterCalls", defaultCalls.get());
            dItem.addProperty("customGetterCalled", customCalls.get() > 0);
            dItem.addProperty("particleSprite", itemBaked != null
                    ? itemBaked.getParticleIcon(ModelData.EMPTY).contents().name().toString() : "null");
            ctx.recordModel("ModelBakerImpl.bake", dItem);

            // 2. Normal block model with custom spriteGetter
            ModelState state2 = uniqueModelState(0.250f);
            defaultCalls.set(0);
            customCalls.set(0);
            BakedModel blockBaked = baker.bake(new ResourceLocation("minecraft", "block/gold_block"), state2, customGetter);
            JsonObject dBlock = new JsonObject();
            dBlock.addProperty("case", "block_model_custom_sprites");
            dBlock.addProperty("bakedNonNull", blockBaked != null);
            dBlock.addProperty("isGui3d", blockBaked != null && blockBaked.isGui3d());
            dBlock.addProperty("usesBlockLight", blockBaked != null && blockBaked.usesBlockLight());
            dBlock.addProperty("useAmbientOcclusion", blockBaked != null && blockBaked.useAmbientOcclusion());
            dBlock.addProperty("defaultGetterCalls", defaultCalls.get());
            dBlock.addProperty("customGetterCalled", customCalls.get() > 0);
            dBlock.addProperty("particleSprite", blockBaked != null
                    ? blockBaked.getParticleIcon(ModelData.EMPTY).contents().name().toString() : "null");
            ctx.recordModel("ModelBakerImpl.bake", dBlock);

            // 3. 2-arg bake(loc, state) uses baker.getModelTextureGetter() (stoneSprite)
            ModelState state3 = uniqueModelState(0.375f);
            defaultCalls.set(0);
            BakedModel twoArgBaked = baker.bake(new ResourceLocation("minecraft", "block/iron_block"), state3);
            JsonObject d2 = new JsonObject();
            d2.addProperty("case", "two_arg_default_sprites");
            d2.addProperty("bakedNonNull", twoArgBaked != null);
            d2.addProperty("isGui3d", twoArgBaked != null && twoArgBaked.isGui3d());
            d2.addProperty("usesBlockLight", twoArgBaked != null && twoArgBaked.usesBlockLight());
            d2.addProperty("useAmbientOcclusion", twoArgBaked != null && twoArgBaked.useAmbientOcclusion());
            d2.addProperty("defaultGetterCalled", defaultCalls.get() > 0);
            d2.addProperty("getModelTextureGetterNonNull", baker.getModelTextureGetter() != null);
            d2.addProperty("particleSprite", twoArgBaked != null
                    ? twoArgBaked.getParticleIcon(ModelData.EMPTY).contents().name().toString() : "null");
            ctx.recordModel("ModelBakerImpl.bake", d2);
        }

        private static ModelState uniqueModelState(float tx) {
            Transformation tf = new Transformation(new Vector3f(tx, 0.0f, 0.0f), null, null, null);
            return new ModelState() {
                @Override
                public Transformation getRotation() {
                    return tf;
                }
            };
        }

        private void cleanupPackDir() {
            if (packDir != null && Files.exists(packDir)) {
                try (var walk = Files.walk(packDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException ignored) {
                }
            }
        }

        @Override
        public void cleanup(Minecraft mc) {
            if (origSelected != null && state < 2) {
                mc.getResourcePackRepository().setSelected(origSelected);
            }
            cleanupPackDir();
        }
    }

    // =========================================================================
    // C10: net.minecraft.client.particle.ParticleEngine#m_107395_ / render / m_107355_ / m_107367_
    // =========================================================================
    private static void runC10ParticleEngine(Minecraft mc, ClientScenarioContext ctx) {
        ParticleEngine pe = mc.particleEngine;
        pe.setLevel(mc.level);
        BlockPos testPos = new BlockPos(2, -60, 2);
        BlockState prevBlock = mc.level.getBlockState(testPos);

        try {
            // 1. makeParticle / createParticle (m_107395_ lookup by ResourceLocation)
            Particle flame = pe.createParticle(ParticleTypes.FLAME, 0.5, -59.0, 0.5, 0.0, 0.0, 0.0);
            JsonObject dMake = new JsonObject();
            dMake.addProperty("flameCreated", flame != null);
            dMake.addProperty("flameClass", flame == null ? "null" : (flame instanceof net.minecraft.client.particle.FlameParticle ? "FlameParticle" : flame.getClass().getSimpleName()));
            ctx.recordReturn("ParticleEngine.createParticle", dMake);

            // 2. Custom ParticleRenderType + Frustum culling with Particle.shouldCull()
            pe.setLevel(mc.level);
            AtomicInteger customTypeBegins = new AtomicInteger(0);
            AtomicInteger customTypeEnds = new AtomicInteger(0);
            ParticleRenderType customType = new ParticleRenderType() {
                @Override
                public void begin(BufferBuilder buf, TextureManager tex) {
                    customTypeBegins.incrementAndGet();
                }

                @Override
                public void end(Tesselator tess) {
                    customTypeEnds.incrementAndGet();
                }

                @Override
                public String toString() {
                    return "VERIFIER_CUSTOM_PARTICLE_TYPE";
                }
            };
            AtomicBoolean culledRendered = new AtomicBoolean(false);
            AtomicBoolean unculledRendered = new AtomicBoolean(false);
            AtomicBoolean noRenderRendered = new AtomicBoolean(false);
            // Position both particles far behind camera at z=+500 (outside frustum)
            TestCullParticle pCulled = new TestCullParticle(mc.level, 0.0, 0.0, 500.0, true, customType, culledRendered);
            TestCullParticle pUnculled = new TestCullParticle(mc.level, 0.0, 0.0, 500.0, false, customType, unculledRendered);
            TestCullParticle pNoRender = new TestCullParticle(mc.level, 0.0, 0.0, -5.0, false, ParticleRenderType.NO_RENDER, noRenderRendered);
            pe.add(pCulled);
            pe.add(pUnculled);
            pe.add(pNoRender);
            pe.tick(); // moves particles from particlesToAdd into particles map

            Matrix4f proj = new Matrix4f().setPerspective((float) Math.toRadians(70.0), 1.0f, 0.05f, 100.0f);
            Frustum frustum = new Frustum(new Matrix4f().identity(), proj);
            frustum.prepare(0.0, 0.0, 0.0);

            pe.render(new PoseStack(), mc.renderBuffers().bufferSource(),
                    mc.gameRenderer.lightTexture(), mc.gameRenderer.getMainCamera(), 0.0f, frustum);

            JsonObject dRender = new JsonObject();
            dRender.addProperty("frustumVisibleAtZ500", frustum.isVisible(pCulled.getBoundingBox()));
            dRender.addProperty("customTypeBegins", customTypeBegins.get());
            dRender.addProperty("customTypeEnds", customTypeEnds.get());
            dRender.addProperty("culledParticleRendered", culledRendered.get());
            dRender.addProperty("unculledParticleRendered", unculledRendered.get());
            dRender.addProperty("noRenderParticleRendered", noRenderRendered.get());
            ctx.recordRenderHook("ParticleEngine.renderCustomAndCull", dRender);

            // 3. destroy() (m_107355_) & addBlockHitEffects() with IClientBlockExtensions cancel
            pe.setLevel(mc.level);
            AtomicBoolean addDestroyCalled = new AtomicBoolean(false);
            activeDestroyEffectsFlag = addDestroyCalled;
            BlockState cancelBlockState = CANCEL_EFFECTS_BLOCK.get().defaultBlockState();
            pe.destroy(testPos, cancelBlockState);
            activeDestroyEffectsFlag = null;
            pe.tick();
            int countAfterCanceledDestroy = Integer.parseInt(pe.countParticles());

            pe.setLevel(mc.level);
            mc.level.setBlock(testPos, cancelBlockState, 3);
            AtomicBoolean addHitCalled = new AtomicBoolean(false);
            activeHitEffectsFlag = addHitCalled;
            pe.addBlockHitEffects(testPos, new BlockHitResult(Vec3.atCenterOf(testPos), Direction.UP, testPos, false));
            activeHitEffectsFlag = null;
            pe.tick();
            int countAfterCanceledHit = Integer.parseInt(pe.countParticles());

            // 4. destroy() + addBlockHitEffects() + crack() on registered TestMod.TEST_ENTITY_BLOCK
            pe.setLevel(mc.level);
            List<String> destroySprites = new ArrayList<>();
            activeParticleIconObserver = destroySprites::add;
            BlockState entityBlockState = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();
            mc.level.setBlock(testPos, entityBlockState, 3);
            pe.destroy(testPos, entityBlockState);
            boolean destroyUsedModelData = destroySprites.contains("pos_true");

            List<String> crackSprites = new ArrayList<>();
            activeParticleIconObserver = crackSprites::add;
            pe.addBlockHitEffects(testPos, new BlockHitResult(Vec3.atCenterOf(testPos), Direction.UP, testPos, false));
            boolean crackUsedModelData = crackSprites.contains("pos_true");
            activeParticleIconObserver = null;

            JsonObject dExt = new JsonObject();
            dExt.addProperty("addDestroyEffectsCalled", addDestroyCalled.get());
            dExt.addProperty("countAfterCanceledDestroy", countAfterCanceledDestroy);
            dExt.addProperty("addHitEffectsCalled", addHitCalled.get());
            dExt.addProperty("countAfterCanceledHit", countAfterCanceledHit);
            dExt.addProperty("destroyUsedUpdateSprite", destroyUsedModelData);
            dExt.addProperty("crackUsedUpdateSprite", crackUsedModelData);
            ctx.recordRenderHook("ParticleEngine.blockEffects", dExt);
        } finally {
            activeDestroyEffectsFlag = null;
            activeHitEffectsFlag = null;
            activeParticleIconObserver = null;
            pe.setLevel(mc.level);
            mc.level.setBlock(testPos, prevBlock, 3);
        }
    }

    private static final class TestCullParticle extends Particle {
        private final boolean cull;
        private final ParticleRenderType type;
        private final AtomicBoolean rendered;

        TestCullParticle(ClientLevel level, double x, double y, double z, boolean cull,
                         ParticleRenderType type, AtomicBoolean rendered) {
            super(level, x, y, z);
            this.cull = cull;
            this.type = type;
            this.rendered = rendered;
            this.lifetime = 20;
        }

        @Override
        public boolean shouldCull() {
            return cull;
        }

        @Override
        public void render(VertexConsumer buf, Camera cam, float partialTick) {
            rendered.set(true);
        }

        @Override
        public ParticleRenderType getRenderType() {
            return type;
        }
    }

    private static final class ModelDataSpriteWrapper extends BakedModelWrapper<BakedModel> {
        ModelDataSpriteWrapper(BakedModel original) {
            super(original);
        }

        @Override
        public @NotNull ModelData getModelData(@NotNull BlockAndTintGetter level, @NotNull BlockPos pos,
                                               @NotNull BlockState state, @NotNull ModelData modelData) {
            ModelData.Builder builder = ModelData.builder().with(MODEL_DATA_POS_PROP, Boolean.TRUE);
            String beTag = modelData.get(MODEL_DATA_BE_PROP);
            if (beTag != null) {
                builder.with(MODEL_DATA_BE_PROP, beTag);
            }
            return builder.build();
        }

        @Override
        public ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand,
                                                 @NotNull ModelData data) {
            if (Thread.currentThread() == activeModelDataThread) {
                Consumer<String> rtObs = activeRebuildRenderTypesObserver;
                if (rtObs != null) {
                    rtObs.accept("pos=" + Boolean.TRUE.equals(data.get(MODEL_DATA_POS_PROP))
                            + ",be=" + data.get(MODEL_DATA_BE_PROP));
                }
                if (activeRebuildMultiLayer) {
                    return ChunkRenderTypeSet.of(RenderType.solid(), RenderType.translucent());
                }
            }
            return super.getRenderTypes(state, rand, data);
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side,
                                                 @NotNull RandomSource rand, @NotNull ModelData extraData,
                                                 @Nullable RenderType renderType) {
            if (Thread.currentThread() == activeModelDataThread && side == Direction.UP) {
                Consumer<String> obs = activeModelDataQuadsObserver;
                if (obs != null) {
                    String rtName = renderType == null ? "null"
                            : RecordingMultiBufferSource.normalizeRenderType(renderType);
                    obs.accept("pos=" + Boolean.TRUE.equals(extraData.get(MODEL_DATA_POS_PROP))
                            + ",be=" + extraData.get(MODEL_DATA_BE_PROP)
                            + ",rt=" + rtName);
                }
            }
            return super.getQuads(state, side, rand, extraData, renderType);
        }

        @Override
        public TextureAtlasSprite getParticleIcon(@NotNull ModelData data) {
            boolean hasPos = Boolean.TRUE.equals(data.get(MODEL_DATA_POS_PROP));
            Consumer<String> obs = activeParticleIconObserver;
            if (obs != null) {
                obs.accept(hasPos ? "pos_true" : "pos_false");
            }
            Function<ResourceLocation, TextureAtlasSprite> atlas =
                    Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            return atlas.apply(new ResourceLocation("minecraft", hasPos ? "block/emerald_block" : "block/stone"));
        }
    }

    // =========================================================================
    // C11: net.minecraft.client.renderer.entity.ItemRenderer#m_115143_ (render)
    // =========================================================================
    private static void runC11ItemRenderer(Minecraft mc, ClientScenarioContext ctx) {
        TextureAtlasSprite stone = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                .apply(new ResourceLocation("minecraft", "block/stone"));
        BakedQuad dummyQuad = new BakedQuad(new int[32], -1, Direction.UP, stone, true);

        // 1. Multi-pass BakedModel with custom applyTransform (handleCameraTransforms) + getRenderPasses + getRenderTypes
        AtomicBoolean transformCalled = new AtomicBoolean(false);
        AtomicReference<String> transformCtx = new AtomicReference<>("");
        AtomicBoolean passACalled = new AtomicBoolean(false);
        AtomicBoolean passBCalled = new AtomicBoolean(false);

        BakedModel passA = new StubPassModel(stone, dummyQuad, RenderType.solid(), passACalled);
        BakedModel passB = new StubPassModel(stone, dummyQuad, RenderType.translucent(), passBCalled);
        BakedModel transformedModel = new StubRootModel(stone, List.of(passA, passB), null, null);
        BakedModel rootModel = new StubRootModel(stone, List.of(passA), (dispCtx, leftHand) -> {
            transformCalled.set(true);
            transformCtx.set(dispCtx.name() + ":left=" + leftHand);
        }, transformedModel);

        RecordingMultiBufferSource buf1 = new RecordingMultiBufferSource();
        PoseStack ps1 = new PoseStack();
        mc.getItemRenderer().render(new ItemStack(Items.DIAMOND), ItemDisplayContext.GUI, false,
                ps1, buf1, 15728880, OverlayTexture.NO_OVERLAY, rootModel);

        JsonObject d1 = new JsonObject();
        d1.addProperty("handleCameraTransformsCalled", transformCalled.get());
        d1.addProperty("transformContext", transformCtx.get());
        d1.addProperty("passACalled", passACalled.get());
        d1.addProperty("passBCalled", passBCalled.get());
        d1.add("renderTypes", toJsonArray(buf1.renderTypeNames));
        d1.addProperty("vertexCount", buf1.totalVertices);
        ctx.recordRenderHook("ItemRenderer.multiPass", d1);

        // 2. Custom IClientItemExtensions.getCustomRenderer().renderByItem(...) when isCustomRenderer() == true
        AtomicBoolean customRendererCalled = new AtomicBoolean(false);
        AtomicReference<String> customCtx = new AtomicReference<>("");
        activeCustomRendererHook = (dispCtx, light) -> {
            customRendererCalled.set(true);
            customCtx.set(dispCtx.name() + ":light=" + light);
        };
        try {
            BakedModel customFlagModel = new CustomRendererFlagModel(stone);
            RecordingMultiBufferSource buf2 = new RecordingMultiBufferSource();
            mc.getItemRenderer().render(new ItemStack(CUSTOM_RENDERER_ITEM.get()), ItemDisplayContext.FIXED, false,
                    new PoseStack(), buf2, 15728880, OverlayTexture.NO_OVERLAY, customFlagModel);
        } finally {
            activeCustomRendererHook = null;
        }

        JsonObject d2 = new JsonObject();
        d2.addProperty("customRendererCalled", customRendererCalled.get());
        d2.addProperty("customContext", customCtx.get());
        ctx.recordRenderHook("ItemRenderer.customRenderer", d2);
    }

    private static final class StubPassModel implements BakedModel {
        private final TextureAtlasSprite sprite;
        private final BakedQuad quad;
        private final RenderType rt;
        private final AtomicBoolean called;

        StubPassModel(TextureAtlasSprite sprite, BakedQuad quad, RenderType rt, AtomicBoolean called) {
            this.sprite = sprite;
            this.quad = quad;
            this.rt = rt;
            this.called = called;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand) {
            if (side == null) {
                called.set(true);
                return List.of(quad);
            }
            return List.of();
        }

        @Override
        public List<RenderType> getRenderTypes(ItemStack stack, boolean fabulous) {
            return List.of(rt);
        }

        @Override public boolean useAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean usesBlockLight() { return false; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleIcon() { return sprite; }
        @Override public ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
    }

    private static final class StubRootModel implements BakedModel {
        private final TextureAtlasSprite sprite;
        private final List<BakedModel> passes;
        private final @Nullable BiConsumerBool onTransform;
        private final @Nullable BakedModel transformedTarget;

        @FunctionalInterface
        interface BiConsumerBool {
            void accept(ItemDisplayContext ctx, boolean leftHand);
        }

        StubRootModel(TextureAtlasSprite sprite, List<BakedModel> passes,
                      @Nullable BiConsumerBool onTransform, @Nullable BakedModel transformedTarget) {
            this.sprite = sprite;
            this.passes = passes;
            this.onTransform = onTransform;
            this.transformedTarget = transformedTarget;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext ctx, PoseStack ps, boolean leftHand) {
            if (onTransform != null) {
                onTransform.accept(ctx, leftHand);
            }
            return transformedTarget != null ? transformedTarget : this;
        }

        @Override
        public List<BakedModel> getRenderPasses(ItemStack stack, boolean fabulous) {
            return passes;
        }

        @Override public List<BakedQuad> getQuads(@Nullable BlockState s, @Nullable Direction d, RandomSource r) { return List.of(); }
        @Override public boolean useAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean usesBlockLight() { return false; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleIcon() { return sprite; }
        @Override public ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
    }

    private static final class CustomRendererFlagModel implements BakedModel {
        private final TextureAtlasSprite sprite;
        CustomRendererFlagModel(TextureAtlasSprite sprite) { this.sprite = sprite; }
        @Override public List<BakedQuad> getQuads(@Nullable BlockState s, @Nullable Direction d, RandomSource r) { return List.of(); }
        @Override public boolean useAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean usesBlockLight() { return false; }
        @Override public boolean isCustomRenderer() { return true; }
        @Override public TextureAtlasSprite getParticleIcon() { return sprite; }
        @Override public ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
    }

    // =========================================================================
    // C12: net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer#m_117118_ (renderArmorPiece)
    // =========================================================================
    private static void runC12ArmorLayer(Minecraft mc, ClientScenarioContext ctx) {
        HumanoidModel<ArmorStand> inner = new HumanoidModel<>(
                mc.getEntityModels().bakeLayer(ModelLayers.ARMOR_STAND_INNER_ARMOR));
        HumanoidModel<ArmorStand> outer = new HumanoidModel<>(
                mc.getEntityModels().bakeLayer(ModelLayers.ARMOR_STAND_OUTER_ARMOR));

        RenderLayerParent<ArmorStand, HumanoidModel<ArmorStand>> parent = new RenderLayerParent<>() {
            @Override
            public HumanoidModel<ArmorStand> getModel() {
                return outer;
            }

            @Override
            public ResourceLocation getTextureLocation(ArmorStand entity) {
                return new ResourceLocation("minecraft", "textures/entity/armorstand/wood.png");
            }
        };
        List<String> dyeModelCalls = new ArrayList<>();
        List<String> plainModelCalls = new ArrayList<>();
        List<String> trimLegsModelCalls = new ArrayList<>();
        RecordingArmorModel customDyeModel = new RecordingArmorModel("dye", dyeModelCalls);
        RecordingArmorModel customPlainModel = new RecordingArmorModel("plain", plainModelCalls);
        RecordingArmorModel customTrimLegsModel = new RecordingArmorModel("trim_legs", trimLegsModelCalls);

        HumanoidArmorLayer<ArmorStand, HumanoidModel<ArmorStand>, HumanoidModel<ArmorStand>> layer =
                new HumanoidArmorLayer<>(parent, inner, outer, mc.getModelManager()) {
                    @Override
                    protected Model getArmorModelHook(ArmorStand entity, ItemStack itemStack, EquipmentSlot slot,
                                                      HumanoidModel<ArmorStand> model) {
                        if (itemStack.is(Items.DIAMOND_LEGGINGS)) {
                            return customTrimLegsModel;
                        }
                        return super.getArmorModelHook(entity, itemStack, slot, model);
                    }
                };

        activeCustomDyeArmorModel = customDyeModel;
        activeCustomPlainArmorModel = customPlainModel;
        try {
            ArmorStand stand = new ArmorStand(mc.level, 0.5, -60.0, 0.5);
            ItemStack chestStack = new ItemStack(CUSTOM_DYE_ARMOR.get());
            chestStack.enchant(Enchantments.UNBREAKING, 1); // triggers renderGlint(..., model)

            // Vanilla DIAMOND_LEGGINGS is in #minecraft:trimmable_armor so ArmorTrim.getTrim succeeds -> triggers renderTrim(..., model)
            ItemStack legsStack = new ItemStack(Items.DIAMOND_LEGGINGS);
            RegistryAccess reg = mc.level.registryAccess();
            Holder<TrimMaterial> trimMat = reg.registryOrThrow(Registries.TRIM_MATERIAL).getHolderOrThrow(TrimMaterials.GOLD);
            Holder<TrimPattern> trimPat = reg.registryOrThrow(Registries.TRIM_PATTERN).getHolderOrThrow(TrimPatterns.COAST);
            ArmorTrim.setTrim(reg, legsStack, new ArmorTrim(trimMat, trimPat));

            stand.setItemSlot(EquipmentSlot.CHEST, chestStack);
            stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(CUSTOM_PLAIN_ARMOR.get()));
            stand.setItemSlot(EquipmentSlot.LEGS, legsStack);

            RecordingMultiBufferSource buf = new RecordingMultiBufferSource();
            layer.render(new PoseStack(), buf, 15728880, stand, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f);

            JsonObject d = new JsonObject();
            d.add("dyeCustomModelCalls", toJsonArray(dyeModelCalls));
            d.add("plainCustomModelCalls", toJsonArray(plainModelCalls));
            d.add("trimLegsCustomModelCalls", toJsonArray(trimLegsModelCalls));
            d.add("renderTypes", toJsonArray(buf.renderTypeNames));
            ctx.recordRenderHook("HumanoidArmorLayer.render", d);
        } finally {
            activeCustomDyeArmorModel = null;
            activeCustomPlainArmorModel = null;
        }
    }

    private static final class RecordingArmorModel extends Model {
        private final String tag;
        private final List<String> calls;

        RecordingArmorModel(String tag, List<String> calls) {
            super(RenderType::entityCutoutNoCull);
            this.tag = tag;
            this.calls = calls;
        }

        @Override
        public void renderToBuffer(PoseStack ps, VertexConsumer vc, int light, int overlay,
                                   float r, float g, float b, float a) {
            calls.add(String.format(Locale.ROOT, "%s:rgba(%.3f,%.3f,%.3f,%.3f)", tag, r, g, b, a));
        }
    }

    private static final class CustomDyeableArmorItem extends ArmorItem implements DyeableLeatherItem {
        CustomDyeableArmorItem() {
            super(ArmorMaterials.IRON, ArmorItem.Type.CHESTPLATE, new Item.Properties());
        }

        @Override
        public int getColor(ItemStack stack) {
            return 0x3366CC;
        }

        @Override
        public @Nullable String getArmorTexture(ItemStack stack, Entity entity, EquipmentSlot slot, String type) {
            return "rotcennoc_verifier:textures/models/armor/custom_dye_" + (type == null ? "base" : type) + ".png";
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(new IClientItemExtensions() {
                @Override
                public @NotNull Model getGenericArmorModel(LivingEntity entity, ItemStack stack,
                                                           EquipmentSlot slot, HumanoidModel<?> original) {
                    Model m = activeCustomDyeArmorModel;
                    return m != null ? m : original;
                }
            });
        }
    }

    private static final class CustomPlainArmorItem extends ArmorItem {
        CustomPlainArmorItem() {
            super(ArmorMaterials.IRON, ArmorItem.Type.HELMET, new Item.Properties());
        }

        @Override
        public @Nullable String getArmorTexture(ItemStack stack, Entity entity, EquipmentSlot slot, String type) {
            return "rotcennoc_verifier:textures/models/armor/custom_plain.png";
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(new IClientItemExtensions() {
                @Override
                public @NotNull Model getGenericArmorModel(LivingEntity entity, ItemStack stack,
                                                           EquipmentSlot slot, HumanoidModel<?> original) {
                    Model m = activeCustomPlainArmorModel;
                    return m != null ? m : original;
                }
            });
        }
    }

    // =========================================================================
    // C13: net.minecraft.client.sounds.SoundEngine#m_120312_ (play)
    // =========================================================================
    private static void runC13SoundEngine(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        final String[] mode = {"normal"};
        final AtomicReference<CountDownLatch> srcLatch = new AtomicReference<>();
        final AtomicReference<String> srcFiredLoc = new AtomicReference<>("");
        final AtomicBoolean srcChannelPlaying = new AtomicBoolean(false);
        final AtomicReference<CountDownLatch> streamLatch = new AtomicReference<>();
        final AtomicReference<String> streamFiredLoc = new AtomicReference<>("");
        final AtomicBoolean streamChannelPlaying = new AtomicBoolean(false);
        final AtomicBoolean canceledSrcLeaked = new AtomicBoolean(false);

        TestSoundInstance replacementSound = new TestSoundInstance(
                new ResourceLocation("rotcennoc_verifier", "replaced_sound"), "minecraft:random/pop", false, null);

        Consumer<PlaySoundEvent> onPlay = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("mode", mode[0]);
            d.addProperty("name", ev.getName());
            d.addProperty("origLoc", ev.getOriginalSound().getLocation().toString());
            if ("cancel".equals(mode[0])) {
                ev.setSound(null);
            } else if ("replace".equals(mode[0])) {
                ev.setSound(replacementSound);
            }
            d.addProperty("outLoc", ev.getSound() == null ? "null" : ev.getSound().getLocation().toString());
            ctx.recordEvent("PlaySoundEvent", d);
        };
        Consumer<PlaySoundSourceEvent> onSource = ev -> {
            String loc = ev.getSound().getLocation().toString();
            if ("cancel_barrier".equals(mode[0]) && loc.contains("canceled_sound")) {
                canceledSrcLeaked.set(true);
            }
            srcFiredLoc.set(loc);
            srcChannelPlaying.set(ev.getChannel() != null && ev.getChannel().playing());
            CountDownLatch l = srcLatch.get();
            if (l != null) {
                l.countDown();
            }
        };
        Consumer<PlayStreamingSourceEvent> onStream = ev -> {
            streamFiredLoc.set(ev.getSound().getLocation().toString());
            streamChannelPlaying.set(ev.getChannel() != null && ev.getChannel().playing());
            CountDownLatch l = streamLatch.get();
            if (l != null) {
                l.countDown();
            }
        };

        MinecraftForge.EVENT_BUS.addListener(onPlay);
        MinecraftForge.EVENT_BUS.addListener(onSource);
        MinecraftForge.EVENT_BUS.addListener(onStream);
        try {
            SoundManager sm = mc.getSoundManager();

            // 1. Normal non-streaming sound -> PlaySoundEvent + PlaySoundSourceEvent + Channel.playing()
            mode[0] = "normal";
            CountDownLatch l1 = new CountDownLatch(1);
            srcFiredLoc.set("");
            srcChannelPlaying.set(false);
            srcLatch.set(l1);
            TestSoundInstance s1 = new TestSoundInstance(
                    new ResourceLocation("rotcennoc_verifier", "normal_sound"), "minecraft:dig/stone1", false, null);
            sm.play(s1);
            boolean ok1 = l1.await(3, TimeUnit.SECONDS);
            sm.stop(s1);
            JsonObject d1 = new JsonObject();
            d1.addProperty("case", "normal");
            d1.addProperty("sourceEventFired", ok1);
            d1.addProperty("sourceLoc", srcFiredLoc.get());
            d1.addProperty("channelPlaying", srcChannelPlaying.get());
            ctx.recordSound("PlaySoundSourceEvent", d1);

            // 2. Replace sound in PlaySoundEvent -> replacement sound plays in PlaySoundSourceEvent
            mode[0] = "replace";
            CountDownLatch l2 = new CountDownLatch(1);
            srcFiredLoc.set("");
            srcChannelPlaying.set(false);
            srcLatch.set(l2);
            TestSoundInstance s2 = new TestSoundInstance(
                    new ResourceLocation("rotcennoc_verifier", "orig_to_replace"), "minecraft:dig/stone1", false, null);
            sm.play(s2);
            boolean ok2 = l2.await(3, TimeUnit.SECONDS);
            sm.stop(replacementSound);
            JsonObject d2 = new JsonObject();
            d2.addProperty("case", "replace");
            d2.addProperty("sourceEventFired", ok2);
            d2.addProperty("sourceLoc", srcFiredLoc.get());
            d2.addProperty("channelPlaying", srcChannelPlaying.get());
            ctx.recordSound("PlaySoundSourceEvent", d2);

            // 3. Cancel sound in PlaySoundEvent -> PlaySoundSourceEvent must NOT fire (FIFO barrier via sentinel)
            mode[0] = "cancel";
            canceledSrcLeaked.set(false);
            TestSoundInstance s3 = new TestSoundInstance(
                    new ResourceLocation("rotcennoc_verifier", "canceled_sound"), "minecraft:dig/stone1", false, null);
            sm.play(s3);
            mode[0] = "cancel_barrier";
            CountDownLatch barrier = new CountDownLatch(1);
            srcLatch.set(barrier);
            TestSoundInstance sentinel = new TestSoundInstance(
                    new ResourceLocation("rotcennoc_verifier", "barrier_sound"), "minecraft:random/click", false, null);
            sm.play(sentinel);
            barrier.await(3, TimeUnit.SECONDS);
            sm.stop(sentinel);
            JsonObject d3 = new JsonObject();
            d3.addProperty("case", "cancel");
            d3.addProperty("canceledSoundSourceLeaked", canceledSrcLeaked.get());
            ctx.recordSound("PlaySoundSourceEvent", d3);

            // 4. Streaming sound -> SoundInstance.getStream(...) + PlayStreamingSourceEvent + Channel.playing()
            mode[0] = "streaming";
            AtomicBoolean customStreamCalled = new AtomicBoolean(false);
            CountDownLatch l4 = new CountDownLatch(1);
            streamFiredLoc.set("");
            streamChannelPlaying.set(false);
            streamLatch.set(l4);
            TestSoundInstance s4 = new TestSoundInstance(
                    new ResourceLocation("rotcennoc_verifier", "stream_sound"), "minecraft:dig/stone1", true, customStreamCalled);
            sm.play(s4);
            boolean ok4 = l4.await(3, TimeUnit.SECONDS);
            sm.stop(s4);
            JsonObject d4 = new JsonObject();
            d4.addProperty("case", "streaming");
            d4.addProperty("customGetStreamCalled", customStreamCalled.get());
            d4.addProperty("streamingSourceEventFired", ok4);
            d4.addProperty("streamLoc", streamFiredLoc.get());
            d4.addProperty("channelPlaying", streamChannelPlaying.get());
            ctx.recordSound("PlayStreamingSourceEvent", d4);
        } finally {
            srcLatch.set(null);
            streamLatch.set(null);
            MinecraftForge.EVENT_BUS.unregister(onPlay);
            MinecraftForge.EVENT_BUS.unregister(onSource);
            MinecraftForge.EVENT_BUS.unregister(onStream);
            mc.getSoundManager().stop();
        }
    }

    private static final class TestSoundInstance extends AbstractSoundInstance {
        private final String soundAsset;
        private final boolean streaming;
        private final @Nullable AtomicBoolean getStreamCalled;

        TestSoundInstance(ResourceLocation id, String soundAsset, boolean streaming,
                          @Nullable AtomicBoolean getStreamCalled) {
            super(id, SoundSource.MASTER, RandomSource.create(1L));
            this.soundAsset = soundAsset;
            this.streaming = streaming;
            this.getStreamCalled = getStreamCalled;
            this.volume = 1.0f;
            this.pitch = 1.0f;
            this.relative = true;
            this.attenuation = Attenuation.NONE;
        }

        @Override
        public WeighedSoundEvents resolve(SoundManager manager) {
            this.sound = new Sound(soundAsset, ConstantFloat.of(1.0f), ConstantFloat.of(1.0f),
                    1, Sound.Type.FILE, streaming, false, 16);
            return new WeighedSoundEvents(this.getLocation(), null);
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary soundBuffers, Sound sound, boolean looping) {
            if (getStreamCalled != null) {
                getStreamCalled.set(true);
            }
            return CompletableFuture.completedFuture(new SilentTestAudioStream());
        }
    }

    private static final class SilentTestAudioStream implements AudioStream {
        private static final AudioFormat FORMAT = new AudioFormat(44100.0f, 16, 1, true, false);
        private boolean consumed = false;

        @Override
        public AudioFormat getFormat() {
            return FORMAT;
        }

        @Override
        public ByteBuffer read(int size) {
            if (consumed) {
                return ByteBuffer.allocateDirect(0);
            }
            consumed = true;
            return ByteBuffer.allocateDirect(Math.min(Math.max(size, 256), 4096));
        }

        @Override
        public void close() {
        }
    }

    // =========================================================================
    // C14: net.minecraft.client.multiplayer.ClientPacketListener#m_205555_ (handleBlockEntityData) + m_7413_
    //      + programmatic world exit and re-enter
    // =========================================================================
    private static final class C14ClientNetworkTask implements ScenarioTask {
        private static final BlockPos BE_POS = new BlockPos(4, -60, 4);

        private final String worldName;
        private int state = 0;
        private int waitTicks = 0;

        // Packet observations
        private final AtomicBoolean serverPingReceived = new AtomicBoolean(false);
        private final AtomicInteger serverPingSeq = new AtomicInteger(-1);
        private final AtomicReference<String> serverPingPayload = new AtomicReference<>("");
        private final AtomicBoolean clientPongReceived = new AtomicBoolean(false);
        private final AtomicInteger clientPongSeq = new AtomicInteger(-1);
        private final AtomicReference<String> clientPongReply = new AtomicReference<>("");

        private ClientSpyBlockEntity spyBe;

        // World exit / re-enter observations
        private final List<String> lifecycleEvents = Collections.synchronizedList(new ArrayList<>());
        private Consumer<ClientPlayerNetworkEvent.LoggingOut> onLogout;
        private Consumer<ClientPlayerNetworkEvent.LoggingIn> onLogin;
        private Consumer<LevelEvent.Unload> onLevelUnload;
        private Consumer<LevelEvent.Load> onLevelLoad;

        C14ClientNetworkTask(String worldName) {
            this.worldName = worldName;
        }

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) {
            if (state == 0) {
                // Step 0: Set up spy BlockEntity on client, send BlockEntityDataPacket + CustomPayload round-trip
                BlockState beState = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();
                mc.level.setBlock(BE_POS, beState, 3);
                spyBe = new ClientSpyBlockEntity(BE_POS, beState);
                mc.level.getChunkAt(BE_POS).setBlockEntity(spyBe);

                ClientVerifierNetwork.setHooks(
                        (seq, payload) -> {
                            serverPingReceived.set(true);
                            serverPingSeq.set(seq);
                            serverPingPayload.set(payload);
                        },
                        (seq, reply) -> {
                            clientPongReceived.set(true);
                            clientPongSeq.set(seq);
                            clientPongReply.set(reply);
                        }
                );

                // Send real C2S -> S2C custom payload through ClientPacketListener#m_7413_
                ClientVerifierNetwork.channel().sendToServer(new ClientVerifierNetwork.ClientPingMsg(42, "hello_client"));

                // Have integrated server send a real ClientboundBlockEntityDataPacket over the real Netty connection
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> {
                        ServerLevel sLvl = srv.overworld();
                        sLvl.setBlock(BE_POS, beState, 2);
                        BlockEntity sBe = sLvl.getBlockEntity(BE_POS);
                        if (sBe instanceof TestBlockEntity tbe) {
                            tbe.setVanillaVal(777);
                            ClientboundBlockEntityDataPacket pkt =
                                    ClientboundBlockEntityDataPacket.create(tbe, BlockEntity::saveWithFullMetadata);
                            for (ServerPlayer sp : srv.getPlayerList().getPlayers()) {
                                sp.connection.send(pkt);
                            }
                        }
                    });
                }
                waitTicks = 0;
                state = 1;
                return false;
            }

            if (state == 1) {
                waitTicks++;
                boolean packetsDone = clientPongReceived.get() && spyBe.loadCalled.get();
                if (!packetsDone && waitTicks < 40) {
                    return false;
                }
                ClientVerifierNetwork.clearHooks();

                // Record deterministic packet observations
                JsonObject beObs = new JsonObject();
                beObs.addProperty("onDataPacketCalled", spyBe.onDataPacketCalled.get());
                beObs.addProperty("onDataPacketHasConnection", spyBe.onDataPacketHasConnection.get());
                beObs.addProperty("loadCalled", spyBe.loadCalled.get());
                beObs.addProperty("vanillaVal", spyBe.getVanillaVal());
                ctx.recordPacket("ClientPacketListener.handleBlockEntityData", beObs);

                JsonObject netObs = new JsonObject();
                netObs.addProperty("serverPingReceived", serverPingReceived.get());
                netObs.addProperty("serverPingSeq", serverPingSeq.get());
                netObs.addProperty("serverPingPayload", serverPingPayload.get());
                netObs.addProperty("clientPongReceived", clientPongReceived.get());
                netObs.addProperty("clientPongSeq", clientPongSeq.get());
                netObs.addProperty("clientPongReply", clientPongReply.get());
                ctx.recordPacket("ClientPacketListener.handleCustomPayload", netObs);

                // Clean up test block on server before disconnect
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> srv.overworld().setBlock(BE_POS, Blocks.AIR.defaultBlockState(), 2));
                }

                // Step 2: Programmatic world exit -> re-enter (observes LoggingOut / Unload / Load / LoggingIn)
                onLogout = ev -> {
                    if (ev.getPlayer() != null) {
                        lifecycleEvents.add("LoggingOut");
                    }
                };
                onLogin = ev -> lifecycleEvents.add("LoggingIn");
                onLevelUnload = ev -> {
                    if (ev.getLevel() instanceof ClientLevel) {
                        lifecycleEvents.add("ClientLevel.Unload");
                    }
                };
                onLevelLoad = ev -> {
                    if (ev.getLevel() instanceof ClientLevel) {
                        lifecycleEvents.add("ClientLevel.Load");
                    }
                };
                MinecraftForge.EVENT_BUS.addListener(onLogout);
                MinecraftForge.EVENT_BUS.addListener(onLogin);
                MinecraftForge.EVENT_BUS.addListener(onLevelUnload);
                MinecraftForge.EVENT_BUS.addListener(onLevelLoad);

                mc.level.disconnect();
                mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Verifier world exit")));
                mc.setScreen(new TitleScreen());
                waitTicks = 0;
                state = 2;
                return false;
            }

            if (state == 2) {
                waitTicks++;
                if (mc.level != null || mc.getSingleplayerServer() != null) {
                    return waitTicks > 100;
                }
                mc.createWorldOpenFlows().loadLevel(new TitleScreen(), worldName);
                waitTicks = 0;
                state = 3;
                return false;
            }

            if (state == 3) {
                waitTicks++;
                if (mc.level == null || mc.player == null || mc.getConnection() == null || mc.screen != null) {
                    return waitTicks > 200;
                }
                stabilizeWorldAndPlayer(mc);
                waitTicks = 0;
                state = 4;
                return false;
            }

            if (state == 4) {
                waitTicks++;
                if (waitTicks < 3) {
                    return false;
                }
                unregisterLifecycle();
                JsonObject life = new JsonObject();
                life.add("events", toJsonArray(lifecycleEvents));
                life.addProperty("inWorldAfterReenter", mc.level != null && mc.player != null);
                ctx.recordEvent("ClientWorld.exitAndReenter", life);
                state = 5;
                return true;
            }
            return true;
        }

        private void unregisterLifecycle() {
            if (onLogout != null) { MinecraftForge.EVENT_BUS.unregister(onLogout); onLogout = null; }
            if (onLogin != null) { MinecraftForge.EVENT_BUS.unregister(onLogin); onLogin = null; }
            if (onLevelUnload != null) { MinecraftForge.EVENT_BUS.unregister(onLevelUnload); onLevelUnload = null; }
            if (onLevelLoad != null) { MinecraftForge.EVENT_BUS.unregister(onLevelLoad); onLevelLoad = null; }
        }

        @Override
        public void cleanup(Minecraft mc) {
            ClientVerifierNetwork.clearHooks();
            unregisterLifecycle();
        }
    }

    private static final class ClientSpyBlockEntity extends TestBlockEntity {
        final AtomicBoolean onDataPacketCalled = new AtomicBoolean(false);
        final AtomicBoolean onDataPacketHasConnection = new AtomicBoolean(false);
        final AtomicBoolean loadCalled = new AtomicBoolean(false);

        ClientSpyBlockEntity(BlockPos pos, BlockState state) {
            super(pos, state);
        }

        @Override
        public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt) {
            onDataPacketCalled.set(true);
            onDataPacketHasConnection.set(net != null);
            super.onDataPacket(net, pkt);
        }

        @Override
        public void load(CompoundTag tag) {
            loadCalled.set(true);
            super.load(tag);
        }
    }

    // =========================================================================
    // C15: net.minecraft.client.renderer.ScreenEffectRenderer#m_110718_ (renderScreenEffect)
    // =========================================================================
    private static void runC15ScreenEffectRenderer(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        final String[] mode = {"uncanceled"};
        final boolean[] cancelOverlay = {false};

        Consumer<RenderBlockScreenEffectEvent> onOverlay = ev -> {
            JsonObject d = new JsonObject();
            d.addProperty("mode", mode[0]);
            d.addProperty("overlayType", ev.getOverlayType().name());
            d.addProperty("block", ev.getBlockState().getBlock().toString());
            if (cancelOverlay[0]) {
                ev.setCanceled(true);
            }
            d.addProperty("canceled", ev.isCanceled());
            ctx.recordEvent("RenderBlockScreenEffectEvent", d);
        };

        Vec3 origPos = mc.player.position();
        float origYRot = mc.player.getYRot();
        float origXRot = mc.player.getXRot();
        int origFire = mc.player.getRemainingFireTicks();
        boolean origNoPhysics = mc.player.noPhysics;

        BlockPos eyePos = new BlockPos(0, -58, 0);
        BlockState origEyeBlock = mc.level.getBlockState(eyePos);
        BlockPos abovePos = eyePos.above();
        BlockState origAboveBlock = mc.level.getBlockState(abovePos);

        Field fluidField = Entity.class.getDeclaredField("forgeFluidTypeOnEyes");
        fluidField.setAccessible(true);
        FluidType origEyeFluid = (FluidType) fluidField.get(mc.player);

        MinecraftForge.EVENT_BUS.addListener(onOverlay);
        try {
            // Pin player pose so eye sits cleanly at (0.5, -57.38, 0.5) inside eyePos=(0,-58,0)
            mc.player.noPhysics = false;
            mc.player.setPos(0.5, -59.0, 0.5);
            mc.player.setYRot(0.0f);
            mc.player.setXRot(0.0f);
            mc.player.yRotO = 0.0f;
            mc.player.xRotO = 0.0f;

            // Upload frame 0 of FIRE_1 sprite to guarantee deterministic fire texture across all tick counts
            mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).bind();
            ModelBakery.FIRE_1.sprite().uploadFirstFrame();

            // 1. BLOCK overlay (using TestMod.TEST_ENTITY_BLOCK whose ModelDataSpriteWrapper distinguishes getTexture vs getParticleIcon)
            mode[0] = "block_uncanceled";
            cancelOverlay[0] = false;
            mc.player.setRemainingFireTicks(0);
            mc.level.setBlock(eyePos, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
            mc.level.setBlock(abovePos, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
            List<String> blockSprites = new ArrayList<>();
            activeParticleIconObserver = blockSprites::add;
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_block_uncanceled", target, "c15_block_uncanceled"));
            activeParticleIconObserver = null;
            JsonObject bInfo = new JsonObject();
            bInfo.addProperty("usedModelDataGetTexture", blockSprites.contains("pos_true"));
            ctx.recordRenderHook("ScreenEffectRenderer.blockTexture", bInfo);

            // 2. BLOCK overlay canceled
            mode[0] = "block_canceled";
            cancelOverlay[0] = true;
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_block_canceled", target, "c15_block_canceled"));
            mc.level.setBlock(eyePos, Blocks.AIR.defaultBlockState(), 3);
            mc.level.setBlock(abovePos, Blocks.AIR.defaultBlockState(), 3);

            // 3. WATER overlay uncanceled + canceled
            mode[0] = "water_uncanceled";
            cancelOverlay[0] = false;
            mc.level.setBlock(eyePos, Blocks.WATER.defaultBlockState(), 3);
            setPlayerEyeInWater(mc.player, fluidField, true);
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_water_uncanceled", target, "c15_water_uncanceled"));

            mode[0] = "water_canceled";
            cancelOverlay[0] = true;
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_water_canceled", target, "c15_water_canceled"));
            setPlayerEyeInWater(mc.player, fluidField, false);
            mc.level.setBlock(eyePos, Blocks.AIR.defaultBlockState(), 3);

            // 4. Custom non-water FluidType overlay (IClientFluidTypeExtensions.renderOverlay)
            mode[0] = "custom_fluid";
            cancelOverlay[0] = false;
            AtomicBoolean customFluidOverlayCalled = new AtomicBoolean(false);
            FluidType customFluid = new FluidType(FluidType.Properties.create()) {
                @Override
                public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
                    consumer.accept(new IClientFluidTypeExtensions() {
                        @Override
                        public void renderOverlay(Minecraft minecraft, PoseStack poseStack) {
                            customFluidOverlayCalled.set(true);
                        }
                    });
                }
            };
            fluidField.set(mc.player, customFluid);
            renderScreenEffectOffscreen(mc, target -> {});
            fluidField.set(mc.player, origEyeFluid);
            JsonObject fInfo = new JsonObject();
            fInfo.addProperty("customFluidOverlayCalled", customFluidOverlayCalled.get());
            ctx.recordRenderHook("ScreenEffectRenderer.customFluid", fInfo);

            // 5. FIRE overlay uncanceled + canceled
            mode[0] = "fire_uncanceled";
            cancelOverlay[0] = false;
            mc.player.setRemainingFireTicks(100);
            mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).bind();
            ModelBakery.FIRE_1.sprite().uploadFirstFrame();
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_fire_uncanceled", target, "c15_fire_uncanceled"));

            mode[0] = "fire_canceled";
            cancelOverlay[0] = true;
            renderScreenEffectOffscreen(mc, target ->
                    ctx.recordScreenshot("screen_effect_fire_canceled", target, "c15_fire_canceled"));
        } finally {
            activeParticleIconObserver = null;
            MinecraftForge.EVENT_BUS.unregister(onOverlay);
            mc.player.setRemainingFireTicks(origFire);
            mc.player.noPhysics = origNoPhysics;
            mc.player.setPos(origPos.x, origPos.y, origPos.z);
            mc.player.setYRot(origYRot);
            mc.player.setXRot(origXRot);
            mc.player.yRotO = origYRot;
            mc.player.xRotO = origXRot;
            mc.level.setBlock(eyePos, origEyeBlock, 3);
            mc.level.setBlock(abovePos, origAboveBlock, 3);
            fluidField.set(mc.player, origEyeFluid);
            setPlayerEyeInWater(mc.player, fluidField, false);
        }
    }

    @SuppressWarnings("unchecked")
    private static void setPlayerEyeInWater(Entity player, Field fluidField, boolean inWater) throws Exception {
        // Forge 1.20.1 patches Entity.isEyeInFluid(FluidTags.WATER) to check forgeFluidTypeOnEyes == ForgeMod.WATER_TYPE
        fluidField.set(player, inWater ? ForgeMod.WATER_TYPE.get() : ForgeMod.EMPTY_TYPE.get());
        for (Field f : Entity.class.getDeclaredFields()) {
            if (Set.class.isAssignableFrom(f.getType())
                    && f.getGenericType().getTypeName().contains("TagKey")) {
                f.setAccessible(true);
                Set<Object> mutable = (Set<Object>) f.get(player);
                if (inWater) {
                    mutable.add(net.minecraft.tags.FluidTags.WATER);
                } else {
                    mutable.remove(net.minecraft.tags.FluidTags.WATER);
                }
                break;
            }
        }
        if (player.isEyeInFluid(net.minecraft.tags.FluidTags.WATER) != inWater) {
            throw new IllegalStateException("Failed to toggle Entity.isEyeInFluid(WATER) to " + inWater);
        }
    }

    // =========================================================================
    // Offscreen rendering & recording helpers
    // =========================================================================
    @FunctionalInterface
    private interface TargetConsumer {
        void accept(RenderTarget target) throws Exception;
    }

    private static void renderInOffscreenOrtho(Minecraft mc, int w, int h, float r, float g, float b,
                                               Consumer<GuiGraphics> draw, TargetConsumer after) throws Exception {
        RenderTarget target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        try {
            target.setClearColor(r, g, b, 1.0f);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);

            Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
            VertexSorting savedSort = RenderSystem.getVertexSorting();
            Matrix4f ortho = new Matrix4f().setOrtho(0.0f, (float) w, (float) h, 0.0f, 1000.0f, 21000.0f);
            RenderSystem.setProjectionMatrix(ortho, VertexSorting.ORTHOGRAPHIC_Z);

            PoseStack mv = RenderSystem.getModelViewStack();
            mv.pushPose();
            mv.setIdentity();
            mv.translate(0.0f, 0.0f, -11000.0f);
            RenderSystem.applyModelViewMatrix();

            GuiGraphics gg = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            draw.accept(gg);
            gg.flush();

            mv.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProj, savedSort);

            after.accept(target);
        } finally {
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static void renderScreenEffectOffscreen(Minecraft mc, TargetConsumer after) throws Exception {
        int w = 160;
        int h = 120;
        RenderTarget target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        try {
            target.setClearColor(0.05f, 0.10f, 0.15f, 1.0f);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);

            Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
            VertexSorting savedSort = RenderSystem.getVertexSorting();
            Matrix4f persp = new Matrix4f().setPerspective((float) Math.toRadians(70.0), (float) w / h, 0.05f, 10.0f);
            RenderSystem.setProjectionMatrix(persp, VertexSorting.DISTANCE_TO_ORIGIN);

            PoseStack mv = RenderSystem.getModelViewStack();
            mv.pushPose();
            mv.setIdentity();
            RenderSystem.applyModelViewMatrix();

            ScreenEffectRenderer.renderScreenEffect(mc, new PoseStack());

            mv.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProj, savedSort);

            after.accept(target);
        } finally {
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    // =========================================================================
    // C16: GameRenderer#pick + MultiPlayerGameMode#getPickRange Forge reach attributes
    // =========================================================================
    private static final class C16ReachClientTask implements ScenarioTask {
        private static final int BASE_Y = -59;
        private static final int BASE_Z = 20;
        private static final BlockPos EXTENDED_BLOCK_POS = new BlockPos(20, BASE_Y, 26);
        private static final BlockPos FAR_BLOCK_POS = new BlockPos(26, BASE_Y, 28);
        private static final double EXTENDED_STAND_X = 22.5;
        private static final double EXTENDED_STAND_Z = 28.5;
        private static final double ZERO_STAND_X = 24.5;
        private static final double ZERO_STAND_Z = 22.5;

        private int state = 0;
        private int waitTicks = 0;
        private UUID extendedStandId;
        private UUID zeroStandId;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (mc.player == null || mc.level == null || mc.gameMode == null) {
                throw new IllegalStateException("c16 requires an in-world client player");
            }
            if (state == 0) {
                preparePlayerLane(mc, 20);
                mc.level.setBlock(EXTENDED_BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
                mc.level.setBlock(FAR_BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv == null) {
                    throw new IllegalStateException("c16 requires the integrated server");
                }
                srv.execute(() -> {
                    ServerLevel level = srv.overworld();
                    level.setBlock(EXTENDED_BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
                    level.setBlock(FAR_BLOCK_POS, Blocks.STONE.defaultBlockState(), 3);
                    extendedStandId = spawnReachArmorStand(level, EXTENDED_STAND_X, EXTENDED_STAND_Z);
                    zeroStandId = spawnReachArmorStand(level, ZERO_STAND_X, ZERO_STAND_Z);
                });
                state = 1;
                return false;
            }
            if (state == 1) {
                waitTicks++;
                boolean extendedPresent = findReachArmorStand(mc, EXTENDED_STAND_X, EXTENDED_STAND_Z) != null;
                boolean zeroPresent = findReachArmorStand(mc, ZERO_STAND_X, ZERO_STAND_Z) != null;
                if (extendedPresent && zeroPresent) {
                    state = 2;
                    return false;
                }
                if (waitTicks > 160) {
                    throw new IllegalStateException("c16 armor stands did not synchronize to the client");
                }
                return false;
            }

            JsonObject direct = new JsonObject();
            setReachAttributes(mc.player, 10.0, 3.0);
            direct.addProperty("blockReach10", mc.gameMode.getPickRange());
            setReachAttributes(mc.player, 0.0, 3.0);
            direct.addProperty("blockReach0", mc.gameMode.getPickRange());
            setReachAttributes(mc.player, 4.5, 3.0);
            direct.addProperty("blockReachDefault", mc.gameMode.getPickRange());
            ctx.recordReturn("MultiPlayerGameMode.getPickRange", direct);

            JsonObject picks = new JsonObject();
            picks.add("extendedBlock", measureReachPick(mc, 20, 10.0, 3.0));
            picks.add("farBlockEntityRay", measureReachPick(mc, 26, 4.5, 10.0));
            picks.add("extendedEntity", measureReachPick(mc, 22, 4.5, 10.0));
            picks.add("zeroEntity", measureReachPick(mc, 24, 4.5, 0.0));
            ctx.recordReturn("GameRenderer.pick", picks);
            return true;
        }

        private static UUID spawnReachArmorStand(ServerLevel level, double x, double z) {
            ArmorStand stand = EntityType.ARMOR_STAND.create(level);
            if (stand == null) {
                throw new IllegalStateException("failed to create c16 armor stand");
            }
            stand.moveTo(x, -60.0, z, 0.0f, 0.0f);
            stand.setNoGravity(true);
            stand.setInvulnerable(true);
            level.addFreshEntity(stand);
            return stand.getUUID();
        }

        private static Entity findReachArmorStand(Minecraft mc, double x, double z) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof ArmorStand
                        && Math.abs(entity.getX() - x) < 0.01
                        && Math.abs(entity.getZ() - z) < 0.01) {
                    return entity;
                }
            }
            return null;
        }

        private static JsonObject measureReachPick(Minecraft mc, int laneX, double blockReach, double entityReach) {
            preparePlayerLane(mc, laneX);
            setReachAttributes(mc.player, blockReach, entityReach);
            mc.hitResult = null;
            mc.crosshairPickEntity = null;
            mc.gameRenderer.pick(1.0F);

            JsonObject out = new JsonObject();
            HitResult hit = mc.hitResult;
            out.addProperty("hitType", hit == null ? "null" : hit.getType().name());
            if (hit != null) {
                out.addProperty("hitLocation", formatVec(hit.getLocation()));
            }
            if (hit instanceof BlockHitResult blockHit) {
                out.addProperty("blockPos", blockHit.getBlockPos().toShortString());
                out.addProperty("blockDirection", blockHit.getDirection().name());
            }
            if (hit instanceof net.minecraft.world.phys.EntityHitResult entityHit) {
                out.addProperty("entityType", entityHit.getEntity().getType().toString());
            }
            out.addProperty("crosshairPickEntity",
                    mc.crosshairPickEntity == null ? "null" : mc.crosshairPickEntity.getType().toString());
            return out;
        }

        private static void preparePlayerLane(Minecraft mc, int laneX) {
            mc.player.setPos(laneX + 0.5, -60.0, BASE_Z + 0.5);
            mc.player.setDeltaMovement(Vec3.ZERO);
            mc.player.setYRot(0.0f);
            mc.player.setXRot(0.0f);
            mc.player.yRotO = 0.0f;
            mc.player.xRotO = 0.0f;
        }

        private static void setReachAttributes(Player player, double blockReach, double entityReach) {
            AttributeInstance block = player.getAttribute(ForgeMod.BLOCK_REACH.get());
            AttributeInstance entity = player.getAttribute(ForgeMod.ENTITY_REACH.get());
            if (block == null || entity == null) {
                throw new IllegalStateException("c16 Forge reach attributes are missing on the client player");
            }
            block.setBaseValue(blockReach);
            entity.setBaseValue(entityReach);
        }

        private static String formatVec(Vec3 v) {
            return String.format(Locale.ROOT, "%.3f,%.3f,%.3f", v.x, v.y, v.z);
        }

        @Override
        public void cleanup(Minecraft mc) {
            if (mc.player != null) {
                try {
                    setReachAttributes(mc.player, 4.5, 3.0);
                } catch (Throwable ignored) {
                }
            }
            if (mc.level != null) {
                mc.level.setBlock(EXTENDED_BLOCK_POS, Blocks.AIR.defaultBlockState(), 3);
                mc.level.setBlock(FAR_BLOCK_POS, Blocks.AIR.defaultBlockState(), 3);
            }
            MinecraftServer srv = mc.getSingleplayerServer();
            if (srv != null) {
                srv.execute(() -> {
                    ServerLevel level = srv.overworld();
                    level.setBlock(EXTENDED_BLOCK_POS, Blocks.AIR.defaultBlockState(), 3);
                    level.setBlock(FAR_BLOCK_POS, Blocks.AIR.defaultBlockState(), 3);
                    for (UUID id : new UUID[]{extendedStandId, zeroStandId}) {
                        if (id != null) {
                            Entity entity = level.getEntity(id);
                            if (entity != null) {
                                entity.discard();
                            }
                        }
                    }
                });
            }
            mc.hitResult = null;
            mc.crosshairPickEntity = null;
            stabilizeWorldAndPlayer(mc);
        }
    }

    // =========================================================================
    // C17: net.minecraft.client.Minecraft#m_91277_ (startUseItem)
    // =========================================================================
    private static final class C17StartUseItemTask implements ScenarioTask {
        private static final double STAND_X = 10.5;
        private static final double STAND_Z = 10.5;
        private static final BlockPos TRAPDOOR_POS = new BlockPos(12, -59, 10);

        private int state = 0;
        private int waitTicks = 0;
        private UUID standId;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (mc.player == null || mc.level == null || mc.gameMode == null) {
                throw new IllegalStateException("c17 requires an in-world client player");
            }
            if (state == 0) {
                mc.player.setPos(11.5, -60.0, 12.5);
                mc.player.setDeltaMovement(Vec3.ZERO);
                mc.level.setBlock(TRAPDOOR_POS, Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
                MinecraftServer srv = mc.getSingleplayerServer();
                if (srv == null) {
                    throw new IllegalStateException("c17 requires the integrated server");
                }
                srv.execute(() -> {
                    ServerLevel level = srv.overworld();
                    level.setBlock(TRAPDOOR_POS, Blocks.OAK_TRAPDOOR.defaultBlockState(), 3);
                    ArmorStand stand = EntityType.ARMOR_STAND.create(level);
                    if (stand == null) {
                        throw new IllegalStateException("failed to create c17 armor stand");
                    }
                    stand.moveTo(STAND_X, -60.0, STAND_Z, 0.0f, 0.0f);
                    stand.setNoGravity(true);
                    stand.setInvulnerable(true);
                    level.addFreshEntity(stand);
                    standId = stand.getUUID();
                });
                state = 1;
                return false;
            }
            if (state == 1) {
                waitTicks++;
                Entity stand = findStand(mc);
                if (stand != null) {
                    runCases(mc, ctx, stand);
                    state = 2;
                    return true;
                }
                if (waitTicks > 160) {
                    throw new IllegalStateException("c17 armor stand did not synchronize to the client");
                }
                return false;
            }
            return true;
        }

        private void runCases(Minecraft mc, ClientScenarioContext ctx, Entity stand) throws Exception {
            HitResult origHit = mc.hitResult;
            ItemStack origMain = mc.player.getItemInHand(InteractionHand.MAIN_HAND).copy();
            ItemStack origOff = mc.player.getItemInHand(InteractionHand.OFF_HAND).copy();
            boolean origShift = mc.player.isShiftKeyDown();

            final boolean[] cancelClick = {false};
            final boolean[] allowSwing = {true};
            final List<String> clickEvents = new ArrayList<>();
            final List<String> emptyEvents = new ArrayList<>();

            Consumer<InputEvent.InteractionKeyMappingTriggered> onClickInput = ev -> {
                if (!ev.isUseItem()) {
                    return;
                }
                clickEvents.add((ev.isUseItem() ? "use" : "other") + ":" + (ev.getKeyMapping() == mc.options.keyUse) + ":" + ev.getHand().name());
                ev.setSwingHand(allowSwing[0]);
                if (cancelClick[0]) {
                    ev.setCanceled(true);
                }
            };
            Consumer<PlayerInteractEvent.EntityInteractSpecific> onEntitySpecific = ev -> {
                if (ev.getLevel().isClientSide() && ev.getTarget() == stand) {
                    ev.setCancellationResult(InteractionResult.SUCCESS);
                    ev.setCanceled(true);
                }
            };
            Consumer<PlayerInteractEvent.RightClickEmpty> onEmptyClick = ev ->
                    emptyEvents.add(ev.getHand().name());

            MinecraftForge.EVENT_BUS.addListener(onClickInput);
            MinecraftForge.EVENT_BUS.addListener(onEntitySpecific);
            MinecraftForge.EVENT_BUS.addListener(onEmptyClick);
            try {
                mc.gameMode.stopDestroyBlock();
                mc.player.setShiftKeyDown(false);
                mc.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                mc.player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

                // 1a. Cancel onClickInput without swing (CP74)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = true;
                allowSwing[0] = false;
                mc.hitResult = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.cancelNoSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 1b. Cancel onClickInput with swing (CP74)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = true;
                allowSwing[0] = true;
                mc.hitResult = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.cancelWithSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 2a. ENTITY interaction allowing swing (CP75)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = false;
                allowSwing[0] = true;
                mc.hitResult = new EntityHitResult(stand, stand.position());
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.entityAllowSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 2b. ENTITY interaction suppressing swing via inputEvent.setSwingHand(false) (CP75)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = false;
                allowSwing[0] = false;
                mc.hitResult = new EntityHitResult(stand, stand.position());
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.entitySuppressSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 3a. BLOCK interaction allowing swing (CP76)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = false;
                allowSwing[0] = true;
                mc.hitResult = new BlockHitResult(Vec3.atCenterOf(TRAPDOOR_POS), Direction.UP, TRAPDOOR_POS, false);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.blockAllowSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 3b. BLOCK interaction suppressing swing via inputEvent.setSwingHand(false) (CP76)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = false;
                allowSwing[0] = false;
                mc.hitResult = new BlockHitResult(Vec3.atCenterOf(TRAPDOOR_POS), Direction.UP, TRAPDOOR_POS, false);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.blockSuppressSwing",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 4a. Empty click on MISS with both hands empty (CP77)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                cancelClick[0] = false;
                allowSwing[0] = true;
                mc.hitResult = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.emptyClickMiss",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));

                // 4b. Main hand non-empty stick, offhand empty on MISS (CP77 guard check)
                clickEvents.clear();
                emptyEvents.clear();
                resetSwing(mc);
                mc.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                mc.player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                mc.hitResult = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
                invokeStartUseItem(mc);
                ctx.recordEvent("Minecraft.startUseItem.mainNonEmptyMiss",
                        useItemObs(clickEvents, emptyEvents, mc.player.swinging, mc.player.swingingArm));
            } finally {
                MinecraftForge.EVENT_BUS.unregister(onClickInput);
                MinecraftForge.EVENT_BUS.unregister(onEntitySpecific);
                MinecraftForge.EVENT_BUS.unregister(onEmptyClick);
                mc.hitResult = origHit;
                mc.player.setItemInHand(InteractionHand.MAIN_HAND, origMain);
                mc.player.setItemInHand(InteractionHand.OFF_HAND, origOff);
                mc.player.setShiftKeyDown(origShift);
                resetSwing(mc);
            }
        }

        private static JsonObject useItemObs(List<String> clicks, List<String> empties, boolean swinging, InteractionHand arm) {
            JsonObject o = new JsonObject();
            o.add("clickEvents", toJsonArray(clicks));
            o.add("emptyEvents", toJsonArray(empties));
            o.addProperty("swinging", swinging);
            o.addProperty("swingArm", swinging && arm != null ? arm.name() : "NONE");
            return o;
        }

        private static void resetSwing(Minecraft mc) {
            mc.player.swinging = false;
            mc.player.swingTime = 0;
        }

        private static void invokeStartUseItem(Minecraft mc) throws Exception {
            Method target = null;
            for (String candidate : new String[]{"m_91277_", "method_1583", "startUseItem"}) {
                try {
                    target = Minecraft.class.getDeclaredMethod(candidate);
                    break;
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (target == null) {
                throw new NoSuchMethodException("Cannot find Minecraft#startUseItem (m_91277_ / method_1583)");
            }
            target.setAccessible(true);
            target.invoke(mc);
        }

        private static Entity findStand(Minecraft mc) {
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity instanceof ArmorStand
                        && Math.abs(entity.getX() - STAND_X) < 0.01
                        && Math.abs(entity.getZ() - STAND_Z) < 0.01) {
                    return entity;
                }
            }
            return null;
        }

        @Override
        public void cleanup(Minecraft mc) {
            if (mc.level != null) {
                mc.level.setBlock(TRAPDOOR_POS, Blocks.AIR.defaultBlockState(), 3);
            }
            MinecraftServer srv = mc.getSingleplayerServer();
            if (srv != null) {
                srv.execute(() -> {
                    ServerLevel level = srv.overworld();
                    level.setBlock(TRAPDOOR_POS, Blocks.AIR.defaultBlockState(), 3);
                    if (standId != null) {
                        Entity e = level.getEntity(standId);
                        if (e != null) {
                            e.discard();
                        }
                    }
                });
            }
            stabilizeWorldAndPlayer(mc);
        }
    }

    // =========================================================================
    // C18: net.minecraft.client.renderer.GameRenderer#m_109093_ (render)
    // =========================================================================
    private static void runC18GameRendererRender(Minecraft mc, ClientScenarioContext ctx) {
        Screen prevScreen = mc.screen;
        boolean prevNoRender = mc.noRender;
        final boolean[] cancelPre = {false};
        final List<String> trace = new ArrayList<>();

        Consumer<ScreenEvent.Render.Pre> onPre = ev -> {
            if (ev.getScreen() instanceof C18ProbeScreen ps) {
                boolean maxMouse = ev.getMouseX() == Integer.MAX_VALUE && ev.getMouseY() == Integer.MAX_VALUE;
                trace.add("Pre:" + ps.tag + ":maxMouse=" + maxMouse);
                if (cancelPre[0]) {
                    ev.setCanceled(true);
                }
            }
        };
        Consumer<ScreenEvent.Render.Post> onPost = ev -> {
            if (ev.getScreen() instanceof C18ProbeScreen ps) {
                boolean maxMouse = ev.getMouseX() == Integer.MAX_VALUE && ev.getMouseY() == Integer.MAX_VALUE;
                trace.add("Post:" + ps.tag + ":maxMouse=" + maxMouse);
            }
        };

        MinecraftForge.EVENT_BUS.addListener(onPre);
        MinecraftForge.EVENT_BUS.addListener(onPost);
        try {
            mc.noRender = false;
            ForgeHooksClient.clearGuiLayers(mc);

            // 1. Single screen normal render (CP78 ortho far plane, CP79 mv translate, CP80 drawScreen Pre/Post)
            trace.clear();
            cancelPre[0] = false;
            C18ProbeScreen single = new C18ProbeScreen("single", trace);
            mc.setScreen(single);
            mc.gameRenderer.render(0.5f, Util.getNanos(), false);
            JsonObject d1 = new JsonObject();
            d1.add("trace", toJsonArray(trace));
            d1.addProperty("projM22", single.projM22);
            d1.addProperty("projM32", single.projM32);
            d1.addProperty("mvM32", single.mvM32);
            d1.addProperty("ggPoseZ", single.ggPoseZ);
            ctx.recordRenderHook("GameRenderer.render.single", d1);

            // 2. Single screen with ScreenEvent.Render.Pre canceled (CP80)
            trace.clear();
            cancelPre[0] = true;
            C18ProbeScreen canceled = new C18ProbeScreen("canceled", trace);
            mc.setScreen(canceled);
            mc.gameRenderer.render(0.5f, Util.getNanos(), false);
            JsonObject d2 = new JsonObject();
            d2.add("trace", toJsonArray(trace));
            d2.addProperty("renderCalled", canceled.renderCalled);
            ctx.recordRenderHook("GameRenderer.render.canceled", d2);

            // 3. Layered screen via ForgeHooksClient.pushGuiLayer (CP78/CP79 1-layer far plane + CP80 layer stack)
            trace.clear();
            cancelPre[0] = false;
            C18ProbeScreen base = new C18ProbeScreen("base", trace);
            C18ProbeScreen top = new C18ProbeScreen("top", trace);
            mc.setScreen(base);
            ForgeHooksClient.pushGuiLayer(mc, top);
            mc.gameRenderer.render(0.5f, Util.getNanos(), false);
            JsonObject d3 = new JsonObject();
            d3.add("trace", toJsonArray(trace));
            d3.addProperty("baseProjM22", base.projM22);
            d3.addProperty("baseProjM32", base.projM32);
            d3.addProperty("baseMvM32", base.mvM32);
            d3.addProperty("baseGgPoseZ", base.ggPoseZ);
            d3.addProperty("topProjM22", top.projM22);
            d3.addProperty("topMvM32", top.mvM32);
            d3.addProperty("topGgPoseZ", top.ggPoseZ);
            ctx.recordRenderHook("GameRenderer.render.layered", d3);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(onPre);
            MinecraftForge.EVENT_BUS.unregister(onPost);
            ForgeHooksClient.clearGuiLayers(mc);
            mc.setScreen(prevScreen);
            mc.noRender = prevNoRender;
        }
    }

    private static final class C18ProbeScreen extends Screen {
        final String tag;
        final List<String> trace;
        boolean renderCalled = false;
        String projM22 = "";
        String projM32 = "";
        String mvM32 = "";
        String ggPoseZ = "";

        C18ProbeScreen(String tag, List<String> trace) {
            super(Component.literal("C18:" + tag));
            this.tag = tag;
            this.trace = trace;
        }

        @Override
        public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
            renderCalled = true;
            Matrix4f proj = RenderSystem.getProjectionMatrix();
            Matrix4f mv = RenderSystem.getModelViewMatrix();
            projM22 = String.format(Locale.ROOT, "%.6f", proj.m22());
            projM32 = String.format(Locale.ROOT, "%.6f", proj.m32());
            mvM32 = String.format(Locale.ROOT, "%.2f", mv.m32());
            ggPoseZ = String.format(Locale.ROOT, "%.2f", gg.pose().last().pose().m32());
            boolean maxMouse = mouseX == Integer.MAX_VALUE && mouseY == Integer.MAX_VALUE;
            trace.add("Render:" + tag + ":maxMouse=" + maxMouse);
            super.render(gg, mouseX, mouseY, partialTick);
        }
    }

    // =========================================================================
    // C19: ShaderInstance.<init>(String), getOrCreate(m_173340_), ShaderInstance$1#applyImport(m_142138_)
    // =========================================================================
    private static void runC19ShaderInstance(Minecraft mc, ClientScenarioContext ctx) throws Exception {
        final String shaderKey = "rotcennoc_verifier:v20_shader";
        final ResourceLocation shaderRl = new ResourceLocation("rotcennoc_verifier", "v20_shader");
        final ResourceLocation jsonRl = new ResourceLocation("rotcennoc_verifier", "shaders/core/v20_shader.json");
        final ResourceLocation mcAliasJsonRl = new ResourceLocation("minecraft", "shaders/core/v20_mc_alias.json");

        ResourceProvider base = mc.getResourceManager();
        List<String> requested = new ArrayList<>();
        ResourceProvider recording = id -> {
            requested.add(id.toString());
            if (id.equals(mcAliasJsonRl)) {
                return base.getResource(jsonRl);
            }
            return base.getResource(id);
        };

        // 1. ResourceLocation ctor -> exercises getOrCreate (CP82) + applyImport (CP83)
        clearShaderCache(shaderKey);
        requested.clear();
        ShaderInstance rlShader = null;
        try {
            rlShader = new ShaderInstance(recording, shaderRl, DefaultVertexFormat.POSITION);
            JsonObject d1 = new JsonObject();
            d1.addProperty("name", rlShader.getName());
            d1.addProperty("linked", rlShader.getId() > 0 && rlShader.getVertexProgram() != null && rlShader.getFragmentProgram() != null);
            d1.add("requestedResources", toJsonArray(requested));
            ctx.recordRenderHook("ShaderInstance.rlCtor", d1);
        } finally {
            if (rlShader != null) {
                rlShader.close();
            }
            clearShaderCache(shaderKey);
        }

        // 2. Deprecated String ctor with mod namespace -> exercises String ctor (CP81) + getOrCreate (CP82) + applyImport (CP83)
        requested.clear();
        ShaderInstance strShader = null;
        try {
            strShader = new ShaderInstance(recording, shaderKey, DefaultVertexFormat.POSITION);
            JsonObject d2 = new JsonObject();
            d2.addProperty("name", strShader.getName());
            d2.addProperty("linked", strShader.getId() > 0 && strShader.getVertexProgram() != null && strShader.getFragmentProgram() != null);
            d2.add("requestedResources", toJsonArray(requested));
            ctx.recordRenderHook("ShaderInstance.stringCtorModNs", d2);
        } finally {
            if (strShader != null) {
                strShader.close();
            }
            clearShaderCache(shaderKey);
        }

        // 3. Deprecated String ctor with explicit "minecraft:" namespace -> verifies name normalization strips "minecraft:"
        requested.clear();
        ShaderInstance mcNsShader = null;
        try {
            mcNsShader = new ShaderInstance(recording, "minecraft:v20_mc_alias", DefaultVertexFormat.POSITION);
            JsonObject d3 = new JsonObject();
            d3.addProperty("name", mcNsShader.getName());
            d3.addProperty("linked", mcNsShader.getId() > 0 && mcNsShader.getVertexProgram() != null && mcNsShader.getFragmentProgram() != null);
            d3.add("requestedResources", toJsonArray(requested));
            ctx.recordRenderHook("ShaderInstance.stringCtorMinecraftNs", d3);
        } finally {
            if (mcNsShader != null) {
                mcNsShader.close();
            }
            clearShaderCache(shaderKey);
        }
    }

    private static void clearShaderCache(String shaderKey) {
        Program.Type.VERTEX.getPrograms().remove(shaderKey);
        Program.Type.FRAGMENT.getPrograms().remove(shaderKey);
    }

    // =========================================================================
    // C20: net.minecraft.client.renderer.LevelRenderer#m_109599_ (renderLevel)
    // =========================================================================
    private static final class C20LevelRenderTask implements ScenarioTask {
        private static final BlockPos BREAK_POS = new BlockPos(10, -59, 8);
        private static final int OUTLINE_ENTITY_ID = 999101;
        private static final int CAM_STAND_ID = 999102;
        private static final int BREAK_BREAKER_ID = 99901;

        private int waitTicks = 0;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (mc.player == null || mc.level == null) {
                throw new IllegalStateException("c20 requires an in-world client player");
            }
            waitTicks++;
            if (waitTicks < 4) {
                return false;
            }
            ChunkRenderDispatcher.RenderChunk rc = C22RebuildTask.findRenderChunkContaining(mc.levelRenderer, BREAK_POS);
            if ((rc == null || rc.getCompiledChunk() == ChunkRenderDispatcher.CompiledChunk.UNCOMPILED) && waitTicks < 120) {
                return false;
            }
            runCases(mc, ctx);
            return true;
        }

        private void runCases(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            Vec3 origPos = mc.player.position();
            double origXo = mc.player.xo;
            double origYo = mc.player.yo;
            double origZo = mc.player.zo;
            float origYRot = mc.player.getYRot();
            float origXRot = mc.player.getXRot();
            float origYRotO = mc.player.yRotO;
            float origXRotO = mc.player.xRotO;
            float origYHeadRot = mc.player.yHeadRot;
            float origYHeadRotO = mc.player.yHeadRotO;
            HitResult origHit = mc.hitResult;
            GraphicsStatus origGraphics = mc.options.graphicsMode().get();
            BlockState origBreakState = mc.level.getBlockState(BREAK_POS);
            TextureAtlas blocksAtlas = mc.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
            Map<ResourceLocation, Object> modelAtlasMap = findModelManagerAtlasMap(mc.getModelManager(), blocksAtlas);
            Object origAtlasEntry = modelAtlasMap.get(TextureAtlas.LOCATION_BLOCKS);

            final List<String> fogModes = new ArrayList<>();
            final List<String> stages = new ArrayList<>();
            final boolean[] captureBlurMipmap = {false};
            final List<String> blurMipmapTrace = new ArrayList<>();
            final boolean[] localPlayerRendered = {false};
            final boolean[] cancelBlockHighlight = {false};
            final List<String> blockHighlights = new ArrayList<>();
            final List<String> entityHighlights = new ArrayList<>();
            final List<BlockEntity> chunkBeToInject = new ArrayList<>();
            final AtomicReference<List<BlockEntity>> injectedChunkBeHost = new AtomicReference<>();

            TextureAtlas spyBlocksAtlas = new TextureAtlas(TextureAtlas.LOCATION_BLOCKS) {
                @Override
                public void load(ResourceManager manager) {
                }

                @Override
                public int getId() {
                    return blocksAtlas.getId();
                }

                @Override
                public void bind() {
                    blocksAtlas.bind();
                }

                @Override
                public void setFilter(boolean blur, boolean mipmap) {
                    blocksAtlas.setFilter(blur, mipmap);
                }

                @Override
                public void setBlurMipmap(boolean blur, boolean mipmap) {
                    if (captureBlurMipmap[0]) {
                        blurMipmapTrace.add("set(" + blur + "," + mipmap + ")");
                    }
                    blocksAtlas.setBlurMipmap(blur, mipmap);
                }

                @Override
                public void restoreLastBlurMipmap() {
                    if (captureBlurMipmap[0]) {
                        blurMipmapTrace.add("restore");
                    }
                    blocksAtlas.restoreLastBlurMipmap();
                }

                @Override
                public TextureAtlasSprite getSprite(ResourceLocation location) {
                    return blocksAtlas.getSprite(location);
                }

                @Override
                public void releaseId() {
                    blocksAtlas.releaseId();
                }

                @Override
                public void close() {
                }
            };
            Object spyAtlasEntry = makeSpyAtlasEntry(origAtlasEntry, spyBlocksAtlas);

            Consumer<ViewportEvent.RenderFog> onFog = ev -> fogModes.add(ev.getMode().name());
            Consumer<RenderLevelStageEvent> onStage = ev -> {
                RenderLevelStageEvent.Stage stage = ev.getStage();
                stages.add(stage.toString());
                if (captureBlurMipmap[0]
                        && (stage == RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS
                        || stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_MIPPED_BLOCKS_BLOCKS
                        || stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS)) {
                    blurMipmapTrace.add("stage:" + stage);
                }
                if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS && !chunkBeToInject.isEmpty()) {
                    try {
                        List<BlockEntity> host = firstVisibleChunkBeList(mc.levelRenderer);
                        if (host != null) {
                            host.addAll(chunkBeToInject);
                            injectedChunkBeHost.set(host);
                        }
                    } catch (Exception e) {
                        throw new RuntimeException("Failed to inject chunk block entities", e);
                    }
                }
            };
            Consumer<RenderPlayerEvent.Pre> onRenderPlayer = ev -> {
                if (ev.getEntity() == mc.player) {
                    localPlayerRendered[0] = true;
                }
            };
            Consumer<RenderHighlightEvent.Block> onBlockHighlight = ev -> {
                blockHighlights.add(ev.getTarget().getBlockPos().toShortString() + ":cancel=" + cancelBlockHighlight[0]);
                if (cancelBlockHighlight[0]) {
                    ev.setCanceled(true);
                }
            };
            Consumer<RenderHighlightEvent.Entity> onEntityHighlight = ev ->
                    entityHighlights.add(ev.getTarget().getEntity().getType().toString());

            MinecraftForge.EVENT_BUS.addListener(onFog);
            MinecraftForge.EVENT_BUS.addListener(onStage);
            MinecraftForge.EVENT_BUS.addListener(onRenderPlayer);
            MinecraftForge.EVENT_BUS.addListener(onBlockHighlight);
            MinecraftForge.EVENT_BUS.addListener(onEntityHighlight);

            PostChain entityEffect = findEntityOutlinePostChain(mc.levelRenderer);
            if (entityEffect == null) {
                throw new IllegalStateException("LevelRenderer entityEffect PostChain is null");
            }

            try {
                // Ensure Fancy mode for Pass 1-3
                if (mc.options.graphicsMode().get() == GraphicsStatus.FABULOUS) {
                    mc.options.graphicsMode().set(GraphicsStatus.FANCY);
                    mc.levelRenderer.graphicsChanged();
                }

                // Place TEST_ENTITY_BLOCK with custom BE ModelData at BREAK_POS
                BlockState entityBlockState = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();
                mc.level.setBlock(BREAK_POS, entityBlockState, 3);
                TestBlockEntity breakBe = new TestBlockEntity(BREAK_POS, entityBlockState) {
                    @Override
                    public @NotNull ModelData getModelData() {
                        return ModelData.builder().with(MODEL_DATA_BE_PROP, "break_be_data").build();
                    }
                };
                mc.level.getChunkAt(BREAK_POS).setBlockEntity(breakBe);
                breakBe.requestModelDataUpdate();

                // Position player looking -Z straight at BREAK_POS (10, -59, 8) with matching old pos/rot for camera lerp
                mc.player.setPos(10.5, -60.0, 10.5);
                mc.player.setDeltaMovement(Vec3.ZERO);
                mc.player.setYRot(180.0f);
                mc.player.setXRot(0.0f);
                mc.player.setYHeadRot(180.0f);
                mc.player.yHeadRotO = 180.0f;
                mc.player.setOldPosAndRot();

                // ---- Pass 1 (Fancy): CP84, CP85, CP86, CP87, CP89, CP90, CP95, CP96, CP97, CP99, CP101, CP103 ----
                fogModes.clear();
                stages.clear();
                blurMipmapTrace.clear();
                blockHighlights.clear();
                entityHighlights.clear();
                captureBlurMipmap[0] = true;
                cancelBlockHighlight[0] = false;

                ArmorStand outlineEntity = new ArmorStand(mc.level, 10.5, -60.0, 8.0) {
                    @Override
                    public boolean hasCustomOutlineRendering(Player player) {
                        return true;
                    }
                };
                outlineEntity.setNoGravity(true);
                outlineEntity.setOldPosAndRot();
                outlineEntity.setId(OUTLINE_ENTITY_ID);
                mc.level.putNonPlayerEntity(OUTLINE_ENTITY_ID, outlineEntity);

                mc.levelRenderer.destroyBlockProgress(BREAK_BREAKER_ID, BREAK_POS, 5);
                List<String> breakQuads = new ArrayList<>();
                activeModelDataThread = Thread.currentThread();
                activeModelDataQuadsObserver = breakQuads::add;

                AtomicBoolean farParticleFancyRendered = new AtomicBoolean(false);
                TestCullParticle farParticleFancy = new TestCullParticle(
                        mc.level, 500.0, 200.0, 500.0, true, ParticleRenderType.PARTICLE_SHEET_OPAQUE, farParticleFancyRendered);
                mc.particleEngine.add(farParticleFancy);
                mc.particleEngine.tick();

                mc.hitResult = new BlockHitResult(Vec3.atCenterOf(BREAK_POS), Direction.SOUTH, BREAK_POS, false);
                zeroPostChainFloats(entityEffect);
                modelAtlasMap.put(TextureAtlas.LOCATION_BLOCKS, spyAtlasEntry);
                try {
                    invokeRenderLevel(mc, mc.player, 0.375f, true);
                } finally {
                    modelAtlasMap.put(TextureAtlas.LOCATION_BLOCKS, origAtlasEntry);
                    captureBlurMipmap[0] = false;
                }

                boolean entityOutlineProcessed = isPostChainProcessed(entityEffect, 0.375f);
                farParticleFancy.remove();
                mc.particleEngine.tick();
                activeModelDataQuadsObserver = null;
                activeModelDataThread = null;
                mc.levelRenderer.destroyBlockProgress(BREAK_BREAKER_ID, BREAK_POS, -1);
                mc.level.removeEntity(OUTLINE_ENTITY_ID, Entity.RemovalReason.DISCARDED);

                JsonObject p1 = new JsonObject();
                p1.add("fogModes", toJsonArray(fogModes));
                p1.add("stages", toJsonArray(stages));
                p1.add("blurMipmapTrace", toJsonArray(blurMipmapTrace));
                p1.addProperty("entityOutlineProcessed", entityOutlineProcessed);
                p1.addProperty("breakQuadsSawBeData", breakQuads.stream().anyMatch(s -> s.contains("be=break_be_data")));
                p1.add("blockHighlights", toJsonArray(blockHighlights));
                p1.addProperty("farParticleRendered", farParticleFancyRendered.get());
                ctx.recordRenderHook("LevelRenderer.renderLevel.pass1Fancy", p1);

                // ---- Pass 2 (Detached camera + Chunk BE cull/outline + Entity highlight): CP88, CP91, CP92, CP98 ----
                fogModes.clear();
                stages.clear();
                blockHighlights.clear();
                entityHighlights.clear();
                localPlayerRendered[0] = false;
                chunkBeToInject.clear();
                injectedChunkBeHost.set(null);

                ArmorStand camStand = new ArmorStand(mc.level, 10.5, -60.0, 13.5);
                camStand.setNoGravity(true);
                camStand.setYRot(180.0f);
                camStand.setXRot(0.0f);
                camStand.setYHeadRot(180.0f);
                camStand.yHeadRotO = 180.0f;
                camStand.setOldPosAndRot();
                camStand.setId(CAM_STAND_ID);
                mc.level.putNonPlayerEntity(CAM_STAND_ID, camStand);

                AtomicBoolean culledChunkBeRendered = new AtomicBoolean(false);
                AtomicBoolean visibleChunkBeRendered = new AtomicBoolean(false);
                BeaconBlockEntity culledChunkBe = makeProbeBeacon(
                        mc.level, BREAK_POS, new AABB(500, 200, 500, 501, 201, 501), false, culledChunkBeRendered);
                BeaconBlockEntity outlineChunkBe = makeProbeBeacon(
                        mc.level, BREAK_POS, new AABB(9, -61, 7, 12, -57, 9), true, visibleChunkBeRendered);
                chunkBeToInject.add(culledChunkBe);
                chunkBeToInject.add(outlineChunkBe);

                mc.hitResult = new EntityHitResult(camStand, camStand.position());
                zeroPostChainFloats(entityEffect);
                try {
                    invokeRenderLevel(mc, camStand, 0.375f, true);
                } finally {
                    List<BlockEntity> host = injectedChunkBeHost.getAndSet(null);
                    if (host != null) {
                        host.remove(culledChunkBe);
                        host.remove(outlineChunkBe);
                    }
                    chunkBeToInject.clear();
                    mc.level.removeEntity(CAM_STAND_ID, Entity.RemovalReason.DISCARDED);
                }
                boolean chunkBeOutlineProcessed = isPostChainProcessed(entityEffect, 0.375f);

                JsonObject p2 = new JsonObject();
                p2.addProperty("localPlayerRenderedDetached", localPlayerRendered[0]);
                p2.addProperty("culledChunkBeRendered", culledChunkBeRendered.get());
                p2.addProperty("visibleChunkBeRendered", visibleChunkBeRendered.get());
                p2.addProperty("chunkBeOutlineProcessed", chunkBeOutlineProcessed);
                p2.add("entityHighlights", toJsonArray(entityHighlights));
                ctx.recordRenderHook("LevelRenderer.renderLevel.pass2DetachedChunkBe", p2);

                // ---- Pass 3 (Global BE cull/outline + Block highlight canceled): CP93, CP94, CP97 ----
                stages.clear();
                blockHighlights.clear();
                cancelBlockHighlight[0] = true;

                AtomicBoolean culledGlobalBeRendered = new AtomicBoolean(false);
                AtomicBoolean visibleGlobalBeRendered = new AtomicBoolean(false);
                BeaconBlockEntity culledGlobalBe = makeProbeBeacon(
                        mc.level, BREAK_POS, new AABB(500, 200, 500, 501, 201, 501), false, culledGlobalBeRendered);
                BeaconBlockEntity outlineGlobalBe = makeProbeBeacon(
                        mc.level, BREAK_POS, new AABB(9, -61, 7, 12, -57, 9), true, visibleGlobalBeRendered);
                List<BlockEntity> addedGlobals = List.of(culledGlobalBe, outlineGlobalBe);
                mc.levelRenderer.updateGlobalBlockEntities(List.of(), addedGlobals);
                mc.hitResult = new BlockHitResult(Vec3.atCenterOf(BREAK_POS), Direction.SOUTH, BREAK_POS, false);
                zeroPostChainFloats(entityEffect);
                try {
                    invokeRenderLevel(mc, mc.player, 0.375f, true);
                } finally {
                    mc.levelRenderer.updateGlobalBlockEntities(addedGlobals, List.of());
                }
                boolean globalBeOutlineProcessed = isPostChainProcessed(entityEffect, 0.375f);

                JsonObject p3 = new JsonObject();
                p3.addProperty("culledGlobalBeRendered", culledGlobalBeRendered.get());
                p3.addProperty("visibleGlobalBeRendered", visibleGlobalBeRendered.get());
                p3.addProperty("globalBeOutlineProcessed", globalBeOutlineProcessed);
                p3.add("blockHighlights", toJsonArray(blockHighlights));
                ctx.recordRenderHook("LevelRenderer.renderLevel.pass3GlobalBe", p3);

                // ---- Pass 4 (Fabulous graphics): CP100, CP102, CP104 ----
                stages.clear();
                cancelBlockHighlight[0] = false;
                mc.options.graphicsMode().set(GraphicsStatus.FABULOUS);
                mc.levelRenderer.graphicsChanged();
                boolean fabulousActive = findTransparencyPostChain(mc.levelRenderer) != null;

                AtomicBoolean farParticleFabRendered = new AtomicBoolean(false);
                TestCullParticle farParticleFab = new TestCullParticle(
                        mc.level, 500.0, 200.0, 500.0, true, ParticleRenderType.PARTICLE_SHEET_OPAQUE, farParticleFabRendered);
                mc.particleEngine.add(farParticleFab);
                mc.particleEngine.tick();

                mc.hitResult = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
                invokeRenderLevel(mc, mc.player, 0.375f, false);

                farParticleFab.remove();
                mc.particleEngine.tick();

                JsonObject p4 = new JsonObject();
                p4.addProperty("fabulousActive", fabulousActive);
                p4.add("stages", toJsonArray(stages));
                p4.addProperty("farParticleRendered", farParticleFabRendered.get());
                ctx.recordRenderHook("LevelRenderer.renderLevel.pass4Fabulous", p4);
            } finally {
                activeModelDataQuadsObserver = null;
                activeModelDataThread = null;
                modelAtlasMap.put(TextureAtlas.LOCATION_BLOCKS, origAtlasEntry);
                MinecraftForge.EVENT_BUS.unregister(onFog);
                MinecraftForge.EVENT_BUS.unregister(onStage);
                MinecraftForge.EVENT_BUS.unregister(onRenderPlayer);
                MinecraftForge.EVENT_BUS.unregister(onBlockHighlight);
                MinecraftForge.EVENT_BUS.unregister(onEntityHighlight);
                mc.levelRenderer.destroyBlockProgress(BREAK_BREAKER_ID, BREAK_POS, -1);
                mc.level.removeEntity(OUTLINE_ENTITY_ID, Entity.RemovalReason.DISCARDED);
                mc.level.removeEntity(CAM_STAND_ID, Entity.RemovalReason.DISCARDED);
                mc.particleEngine.setLevel(mc.level);
                mc.options.graphicsMode().set(origGraphics);
                mc.levelRenderer.graphicsChanged();
                mc.level.setBlock(BREAK_POS, origBreakState, 3);
                mc.hitResult = origHit;
                mc.player.setPos(origPos.x, origPos.y, origPos.z);
                mc.player.xo = origXo;
                mc.player.yo = origYo;
                mc.player.zo = origZo;
                mc.player.setYRot(origYRot);
                mc.player.setXRot(origXRot);
                mc.player.yRotO = origYRotO;
                mc.player.xRotO = origXRotO;
                mc.player.setYHeadRot(origYHeadRot);
                mc.player.yHeadRotO = origYHeadRotO;
            }
        }

        @SuppressWarnings("unchecked")
        private static Map<ResourceLocation, Object> findModelManagerAtlasMap(
                ModelManager modelManager, TextureAtlas expectedBlocksAtlas) throws Exception {
            for (Field f : ModelManager.class.getDeclaredFields()) {
                f.setAccessible(true);
                Object val = f.get(modelManager);
                if (val == null || f.getType().isPrimitive()) {
                    continue;
                }
                if (val instanceof Map<?, ?> m && containsAtlasEntry(m, expectedBlocksAtlas)) {
                    return (Map<ResourceLocation, Object>) m;
                }
                for (Field inner : val.getClass().getDeclaredFields()) {
                    if (Map.class.isAssignableFrom(inner.getType())) {
                        inner.setAccessible(true);
                        Object innerVal = inner.get(val);
                        if (innerVal instanceof Map<?, ?> m && containsAtlasEntry(m, expectedBlocksAtlas)) {
                            return (Map<ResourceLocation, Object>) m;
                        }
                    }
                }
            }
            throw new IllegalStateException("Could not locate ModelManager AtlasSet map");
        }

        private static boolean containsAtlasEntry(Map<?, ?> map, TextureAtlas expectedBlocksAtlas) throws Exception {
            Object entry = map.get(TextureAtlas.LOCATION_BLOCKS);
            if (entry == null) {
                return false;
            }
            if (entry == expectedBlocksAtlas) {
                return true;
            }
            for (Field ef : entry.getClass().getDeclaredFields()) {
                if (TextureAtlas.class.isAssignableFrom(ef.getType())) {
                    ef.setAccessible(true);
                    if (ef.get(entry) == expectedBlocksAtlas) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static Object makeSpyAtlasEntry(Object origEntry, TextureAtlas spyAtlas) throws Exception {
            if (origEntry instanceof TextureAtlas) {
                return spyAtlas;
            }
            ResourceLocation origInfoLoc = null;
            for (Field ef : origEntry.getClass().getDeclaredFields()) {
                if (ef.getType() == ResourceLocation.class) {
                    ef.setAccessible(true);
                    origInfoLoc = (ResourceLocation) ef.get(origEntry);
                    break;
                }
            }
            for (Constructor<?> ctor : origEntry.getClass().getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                if (pt.length == 2 && pt[0] == TextureAtlas.class && pt[1] == ResourceLocation.class) {
                    ctor.setAccessible(true);
                    return ctor.newInstance(spyAtlas, origInfoLoc);
                }
            }
            throw new IllegalStateException("Could not construct spy AtlasEntry for " + origEntry.getClass().getName());
        }

        private static void invokeRenderLevel(Minecraft mc, Entity camEntity, float partialTick, boolean renderOutline) {
            Camera camera = mc.gameRenderer.getMainCamera();
            camera.setup(mc.level, camEntity, false, false, partialTick);
            Matrix4f proj = mc.gameRenderer.getProjectionMatrix(70.0);
            PoseStack ps = new PoseStack();
            ps.mulPose(Axis.XP.rotationDegrees(camera.getXRot()));
            ps.mulPose(Axis.YP.rotationDegrees(camera.getYRot() + 180.0f));
            mc.levelRenderer.prepareCullFrustum(ps, camera.getPosition(), proj);
            mc.levelRenderer.renderLevel(
                    ps,
                    partialTick,
                    Util.getNanos(),
                    renderOutline,
                    camera,
                    mc.gameRenderer,
                    mc.gameRenderer.lightTexture(),
                    proj
            );
        }

        private static BeaconBlockEntity makeProbeBeacon(ClientLevel level, BlockPos pos, AABB renderBox,
                                                         boolean customOutline, AtomicBoolean renderedFlag) {
            BeaconBlockEntity be = new BeaconBlockEntity(pos, Blocks.BEACON.defaultBlockState()) {
                @Override
                public AABB getRenderBoundingBox() {
                    return renderBox;
                }

                @Override
                public boolean hasCustomOutlineRendering(Player player) {
                    return customOutline;
                }

                @Override
                public List<BeaconBeamSection> getBeamSections() {
                    renderedFlag.set(true);
                    return List.of();
                }
            };
            be.setLevel(level);
            return be;
        }

        private static PostChain findEntityOutlinePostChain(LevelRenderer lr) throws Exception {
            for (Field f : LevelRenderer.class.getDeclaredFields()) {
                if (f.getType() == PostChain.class) {
                    f.setAccessible(true);
                    PostChain pc = (PostChain) f.get(lr);
                    if (pc != null && pc.getName().contains("entity_outline")) {
                        return pc;
                    }
                }
            }
            return null;
        }

        private static PostChain findTransparencyPostChain(LevelRenderer lr) throws Exception {
            for (Field f : LevelRenderer.class.getDeclaredFields()) {
                if (f.getType() == PostChain.class) {
                    f.setAccessible(true);
                    PostChain pc = (PostChain) f.get(lr);
                    if (pc != null && pc.getName().contains("transparency")) {
                        return pc;
                    }
                }
            }
            return null;
        }

        private static void zeroPostChainFloats(PostChain pc) throws Exception {
            for (Field f : PostChain.class.getDeclaredFields()) {
                if (f.getType() == float.class) {
                    f.setAccessible(true);
                    f.setFloat(pc, 0.0f);
                }
            }
        }

        private static boolean isPostChainProcessed(PostChain pc, float expectedStamp) throws Exception {
            for (Field f : PostChain.class.getDeclaredFields()) {
                if (f.getType() == float.class) {
                    f.setAccessible(true);
                    if (Math.abs(f.getFloat(pc) - expectedStamp) < 1.0e-4f) {
                        return true;
                    }
                }
            }
            return false;
        }

        @SuppressWarnings("unchecked")
        private static List<BlockEntity> firstVisibleChunkBeList(LevelRenderer lr) throws Exception {
            for (Field f : LevelRenderer.class.getDeclaredFields()) {
                if (ObjectArrayList.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    ObjectArrayList<?> list = (ObjectArrayList<?>) f.get(lr);
                    if (list != null && !list.isEmpty()) {
                        Object info = list.get(0);
                        for (Field cf : info.getClass().getDeclaredFields()) {
                            if (cf.getType() == ChunkRenderDispatcher.RenderChunk.class) {
                                cf.setAccessible(true);
                                ChunkRenderDispatcher.RenderChunk rc = (ChunkRenderDispatcher.RenderChunk) cf.get(info);
                                return rc.getCompiledChunk().getRenderableBlockEntities();
                            }
                        }
                    }
                }
            }
            return null;
        }
    }

    // =========================================================================
    // C21: net.minecraft.client.renderer.block.LiquidBlockRenderer#m_234369_ (tesselate)
    // =========================================================================
    private static void runC21LiquidRenderer(Minecraft mc, ClientScenarioContext ctx) {
        Function<ResourceLocation, TextureAtlasSprite> atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        TextureAtlasSprite stoneSprite = atlas.apply(new ResourceLocation("minecraft", "block/stone"));
        TextureAtlasSprite dirtSprite = atlas.apply(new ResourceLocation("minecraft", "block/dirt"));
        TextureAtlasSprite diamondSprite = atlas.apply(new ResourceLocation("minecraft", "block/diamond_block"));

        BlockPos origin = new BlockPos(0, 64, 0);
        BlockState waterBlock = Blocks.WATER.defaultBlockState();

        // Case 1: Custom Forge FluidType with custom still/flowing/overlay sprites + translucent ARGB tint + custom overlay block
        AtomicInteger overlayChecks = new AtomicInteger(0);
        FluidState customState = LIQUID_CUSTOM_FLUID.get().defaultFluidState();
        BlockAndTintGetter view1 = makeLiquidTestView(origin, waterBlock, customState, LIQUID_OVERLAY_BLOCK.get().defaultBlockState());
        RecordingFluidConsumer vc1 = new RecordingFluidConsumer(stoneSprite, dirtSprite, diamondSprite);
        activeLiquidOverlayChecks = overlayChecks;
        try {
            mc.getBlockRenderer().renderLiquid(origin, view1, vc1, waterBlock, customState);
        } finally {
            activeLiquidOverlayChecks = null;
        }

        JsonObject d1 = new JsonObject();
        d1.addProperty("vertexCount", vc1.vertexCount);
        d1.addProperty("usedStill", vc1.usedStill);
        d1.addProperty("usedFlowing", vc1.usedFlowing);
        d1.addProperty("usedOverlay", vc1.usedOverlay);
        d1.addProperty("firstRgba", vc1.firstRgba);
        d1.addProperty("overlayCheckCount", overlayChecks.get());
        ctx.recordRenderHook("LiquidBlockRenderer.tesselate.customFluid", d1);

        // Case 2: Custom Forge FluidType with null overlay texture next to Blocks.GLASS (must NOT substitute waterOverlay)
        FluidState noOverlayState = LIQUID_NO_OVERLAY_FLUID.get().defaultFluidState();
        BlockAndTintGetter view2 = makeLiquidTestView(origin, waterBlock, noOverlayState, Blocks.GLASS.defaultBlockState());
        RecordingFluidConsumer vc2 = new RecordingFluidConsumer(stoneSprite, dirtSprite, diamondSprite);
        mc.getBlockRenderer().renderLiquid(origin, view2, vc2, waterBlock, noOverlayState);

        JsonObject d2 = new JsonObject();
        d2.addProperty("vertexCount", vc2.vertexCount);
        d2.addProperty("usedStill", vc2.usedStill);
        d2.addProperty("usedFlowing", vc2.usedFlowing);
        d2.addProperty("usedOverlay", vc2.usedOverlay);
        d2.addProperty("firstRgba", vc2.firstRgba);
        ctx.recordRenderHook("LiquidBlockRenderer.tesselate.nullOverlay", d2);
    }

    private static BlockAndTintGetter makeLiquidTestView(BlockPos origin, BlockState centerBlock,
                                                         FluidState centerFluid, BlockState eastBlock) {
        BlockPos eastPos = origin.east();
        return new BlockAndTintGetter() {
            @Override
            public float getShade(Direction direction, boolean shade) {
                return 1.0f;
            }

            @Override
            public LevelLightEngine getLightEngine() {
                return null;
            }

            @Override
            public int getBrightness(LightLayer type, BlockPos pos) {
                return 15;
            }

            @Override
            public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
                return 0x00FF00;
            }

            @Override
            public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                if (pos.equals(origin)) {
                    return centerBlock;
                }
                if (pos.equals(eastPos)) {
                    return eastBlock;
                }
                return Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                if (pos.equals(origin)) {
                    return centerFluid;
                }
                return Fluids.EMPTY.defaultFluidState();
            }

            @Override
            public int getHeight() {
                return 256;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };
    }

    private static final class RecordingFluidConsumer implements VertexConsumer {
        private final TextureAtlasSprite still;
        private final TextureAtlasSprite flowing;
        private final TextureAtlasSprite overlay;
        int vertexCount = 0;
        boolean usedStill = false;
        boolean usedFlowing = false;
        boolean usedOverlay = false;
        String firstRgba = "";

        RecordingFluidConsumer(TextureAtlasSprite still, TextureAtlasSprite flowing, TextureAtlasSprite overlay) {
            this.still = still;
            this.flowing = flowing;
            this.overlay = overlay;
        }

        @Override public VertexConsumer vertex(double x, double y, double z) { return this; }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            if (firstRgba.isEmpty()) {
                firstRgba = r + "," + g + "," + b + "," + a;
            }
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            if (inSprite(still, u, v)) usedStill = true;
            if (inSprite(flowing, u, v)) usedFlowing = true;
            if (inSprite(overlay, u, v)) usedOverlay = true;
            return this;
        }

        private static boolean inSprite(TextureAtlasSprite s, float u, float v) {
            float eps = 1.0e-5f;
            return u >= s.getU0() - eps && u <= s.getU1() + eps
                    && v >= s.getV0() - eps && v <= s.getV1() + eps;
        }

        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() { vertexCount++; }
        @Override public void defaultColor(int r, int g, int b, int a) { }
        @Override public void unsetDefaultColor() { }
    }

    // =========================================================================
    // C22: ChunkRenderDispatcher$RenderChunk$RebuildTask#m_234467_ (compile)
    // =========================================================================
    private static final class C22RebuildTask implements ScenarioTask {
        private static final BlockPos TARGET_POS = new BlockPos(10, -59, 10);
        private int waitTicks = 0;

        @Override
        public boolean tick(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            if (mc.player == null || mc.level == null) {
                throw new IllegalStateException("c22 requires an in-world client player");
            }
            waitTicks++;
            if (waitTicks < 4) {
                return false;
            }
            runCase(mc, ctx);
            return true;
        }

        @SuppressWarnings("unchecked")
        private void runCase(Minecraft mc, ClientScenarioContext ctx) throws Exception {
            BlockState origState = mc.level.getBlockState(TARGET_POS);
            ChunkBufferBuilderPack pack = new ChunkBufferBuilderPack();
            List<String> renderTypeCalls = new ArrayList<>();
            List<String> quadCalls = new ArrayList<>();
            try {
                BlockState entityBlockState = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();
                mc.level.setBlock(TARGET_POS, entityBlockState, 3);
                TestBlockEntity be = new TestBlockEntity(TARGET_POS, entityBlockState) {
                    @Override
                    public @NotNull ModelData getModelData() {
                        return ModelData.builder().with(MODEL_DATA_BE_PROP, "chunk_be_tag").build();
                    }
                };
                mc.level.getChunkAt(TARGET_POS).setBlockEntity(be);
                be.requestModelDataUpdate();

                ChunkRenderDispatcher.RenderChunk targetChunk = findRenderChunkContaining(mc.levelRenderer, TARGET_POS);
                if (targetChunk == null) {
                    throw new IllegalStateException("No RenderChunk found containing " + TARGET_POS);
                }

                Method createCompileTask = findSingleParamMethod(targetChunk.getClass(), RenderRegionCache.class);
                Object rebuildTask = createCompileTask.invoke(targetChunk, new RenderRegionCache());
                Method compileMethod = findCompileMethod(rebuildTask.getClass());

                activeModelDataThread = Thread.currentThread();
                activeRebuildMultiLayer = true;
                activeRebuildRenderTypesObserver = renderTypeCalls::add;
                activeModelDataQuadsObserver = quadCalls::add;

                Object compileResults = compileMethod.invoke(rebuildTask, 0.0f, 0.0f, 0.0f, pack);

                activeRebuildMultiLayer = false;
                activeRebuildRenderTypesObserver = null;
                activeModelDataQuadsObserver = null;
                activeModelDataThread = null;

                Map<RenderType, BufferBuilder.RenderedBuffer> renderedLayers = extractRenderedLayers(compileResults);
                List<String> layerNames = new ArrayList<>();
                for (Map.Entry<RenderType, BufferBuilder.RenderedBuffer> e : renderedLayers.entrySet()) {
                    layerNames.add(RecordingMultiBufferSource.normalizeRenderType(e.getKey()));
                    e.getValue().release();
                }
                Collections.sort(layerNames);

                JsonObject out = new JsonObject();
                out.add("renderTypeCalls", toJsonArray(renderTypeCalls));
                out.add("quadCalls", toJsonArray(quadCalls));
                out.add("renderedLayers", toJsonArray(layerNames));
                ctx.recordRenderHook("RebuildTask.compile", out);
            } finally {
                activeRebuildMultiLayer = false;
                activeRebuildRenderTypesObserver = null;
                activeModelDataQuadsObserver = null;
                activeModelDataThread = null;
                pack.discardAll();
                mc.level.setBlock(TARGET_POS, origState, 3);
            }
        }

        private static ChunkRenderDispatcher.RenderChunk findRenderChunkContaining(LevelRenderer lr, BlockPos pos) throws Exception {
            int secX = pos.getX() & ~15;
            int secY = pos.getY() & ~15;
            int secZ = pos.getZ() & ~15;
            ViewArea viewArea = null;
            for (Field f : LevelRenderer.class.getDeclaredFields()) {
                if (ViewArea.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    viewArea = (ViewArea) f.get(lr);
                    break;
                }
            }
            if (viewArea == null) {
                return null;
            }
            for (Field f : ViewArea.class.getDeclaredFields()) {
                if (f.getType() == ChunkRenderDispatcher.RenderChunk[].class) {
                    f.setAccessible(true);
                    ChunkRenderDispatcher.RenderChunk[] chunks = (ChunkRenderDispatcher.RenderChunk[]) f.get(viewArea);
                    if (chunks != null) {
                        for (ChunkRenderDispatcher.RenderChunk rc : chunks) {
                            BlockPos o = rc.getOrigin();
                            if (o.getX() == secX && o.getY() == secY && o.getZ() == secZ) {
                                return rc;
                            }
                        }
                    }
                }
            }
            return null;
        }

        private static Method findSingleParamMethod(Class<?> owner, Class<?> paramType) throws NoSuchMethodException {
            for (Method m : owner.getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 1 && pt[0] == paramType && m.getReturnType() != void.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
            throw new NoSuchMethodException("No non-void method(" + paramType.getSimpleName() + ") on " + owner.getName());
        }

        private static Method findCompileMethod(Class<?> owner) throws NoSuchMethodException {
            for (Method m : owner.getDeclaredMethods()) {
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 4
                        && pt[0] == float.class
                        && pt[1] == float.class
                        && pt[2] == float.class
                        && pt[3] == ChunkBufferBuilderPack.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
            throw new NoSuchMethodException("No compile(float,float,float,ChunkBufferBuilderPack) on " + owner.getName());
        }

        @SuppressWarnings("unchecked")
        private static Map<RenderType, BufferBuilder.RenderedBuffer> extractRenderedLayers(Object compileResults) throws Exception {
            for (Field f : compileResults.getClass().getDeclaredFields()) {
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return (Map<RenderType, BufferBuilder.RenderedBuffer>) f.get(compileResults);
                }
            }
            throw new IllegalStateException("No Map field in " + compileResults.getClass().getName());
        }
    }

    private static JsonArray toJsonArray(List<String> list) {
        JsonArray arr = new JsonArray();
        for (String s : list) {
            arr.add(s);
        }
        return arr;
    }

    private static final class RecordingMultiBufferSource implements MultiBufferSource {
        final List<String> renderTypeNames = new ArrayList<>();
        int totalVertices = 0;

        @Override
        public VertexConsumer getBuffer(RenderType rt) {
            renderTypeNames.add(normalizeRenderType(rt));
            return new VertexConsumer() {
                @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
                @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
                @Override public VertexConsumer uv(float u, float v) { return this; }
                @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
                @Override public VertexConsumer uv2(int u, int v) { return this; }
                @Override public VertexConsumer normal(float x, float y, float z) { return this; }
                @Override public void endVertex() { totalVertices++; }
                @Override public void defaultColor(int r, int g, int b, int a) { }
                @Override public void unsetDefaultColor() { }
            };
        }

        private static String normalizeRenderType(RenderType rt) {
            String raw = rt.toString();
            String typeName = raw;
            if (raw.startsWith("RenderType[")) {
                int colon = raw.indexOf(':', 11);
                int end = raw.indexOf(']', 11);
                int cut = (colon > 0 && (end < 0 || colon < end)) ? colon : end;
                if (cut > 11) {
                    typeName = raw.substring(11, cut);
                }
            }
            String texture = "";
            int texStart = raw.indexOf("texture[Optional[");
            if (texStart >= 0) {
                int valStart = texStart + "texture[Optional[".length();
                int valEnd = raw.indexOf(']', valStart);
                if (valEnd > valStart) {
                    texture = raw.substring(valStart, valEnd);
                }
            }
            return texture.isEmpty() ? typeName : typeName + "|" + texture;
        }
    }
}
