package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Multimap;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.datafixers.types.templates.TypeTemplate;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.testmod.TestBedBlock;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestItemHandlerBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.testmod.TestNetwork;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.stats.Stats;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Unit;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.behavior.declarative.MemoryAccessor;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.storage.loot.Deserializers;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.ValidationContext;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.functions.LootingEnchantFunction;
import net.minecraft.world.level.storage.loot.entries.LootTableReference;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceWithLootingCondition;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.CapabilityProvider;
import net.minecraftforge.event.AnvilUpdateEvent;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.ItemAttributeModifierEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.brewing.PotionBrewEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingBreatheEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDrownEvent;
import net.minecraftforge.event.entity.living.LivingGetProjectileEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LootingLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.entity.player.ArrowLooseEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.event.entity.player.PlayerSpawnPhantomsEvent;
import net.minecraftforge.event.entity.player.SleepingTimeCheckEvent;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * First batch of 10 server-side scenarios spanning 10 distinct Minecraft packages:
 *  S01 net.minecraft.world.entity               LivingEntity.m_6475_ (actuallyHurt)
 *  S02 net.minecraft.server.level               ServerPlayerGameMode.m_9280_ (destroyBlock)
 *  S03 net.minecraft.world.item                 ItemStack (superclass, ctors, caps, save, copy, equality)
 *  S04 net.minecraft.world.level                Explosion (<init>, explode, finalizeExplosion, getPosition, getExploder)
 *  S05 net.minecraft.commands                   Commands.m_242674_ (performCommand)
 *  S06 net.minecraft.world.inventory            AnvilMenu.m_6640_ (createResult)
 *  S07 net.minecraft.server.network             ServerGamePacketListenerImpl.m_7423_ (handleCustomPayload)
 *  S08 net.minecraft.network                    FriendlyByteBuf.m_130055_/writeItemStack & m_130267_ (readItem)
 *  S09 net.minecraft.world.level.block.entity   BlockEntity.m_183515_ (saveAdditional) & m_142466_ (load) [save & reload]
 *  S10 net.minecraft.world.level.block          CropBlock.m_213898_ (randomTick)
 *
 * Scenarios only describe actions and record observations; they contain no expected values.
 */
public final class Scenarios {
    public static final List<String> ALL = List.of(
            "s01_living_hurt",
            "s02_destroy_block",
            "s03_itemstack_caps",
            "s04_explosion",
            "s05_commands",
            "s06_anvil_menu",
            "s07_custom_payload_network",
            "s08_friendly_byte_buf",
            "s09_block_entity_save_reload",
            "s10_crop_random_tick",
            "s11_loot_table",
            "s12_tags",
            "s12b_registry_codecs",
            "s13_furnace_brewing_hopper",
            "s14_entities_sleep_dimension",
            "s15_items_recipes_chunk",
            "s15b_structures_fix",
            "s16_reach_server",
            "s17_looting_modifier",
            "s18_projectile_impact",
            "s19_animal_breeding",
            "s20_persistent_entity_add",
            "s21_player_break_speed",
            "s22_bow_release",
            "s23_item_pickup",
            "s24_explosion_detonate",
            "s25_crop_growth_speed",
            "s26_living_drops",
            "s27_living_fall",
            "s28_mob_effect_added",
            "s29_item_use_finish",
            "s30_player_projectile",
            "s31_level_explode",
            "s32_distance_forced_ticket",
            "s33_cat_spawner",
            "s34_phantom_spawner",
            "s35_start_attacking",
            "s36_chunk_save_event",
            "s37_player_login",
            "s38_living_breathe",
            "s39_ranged_bow",
            "s40_entity_fluid",
            "s41_chest_set_state",
            "s42_potion_brewing",
            "s43_blocks_rails",
            "s44_level_get_chunk",
        "s45_base_spawner",
        "s46_level_set_block",
        "s47_natural_spawner",
        "s48_structure_template"
    );

    public static final BlockPos S09_BE_POS = new BlockPos(900, 100, 900);

    private Scenarios() {
    }

    /** Force-loads all active scenario arena chunks so entity sections are ENTITY_TICKING before scenarios run. */
    public static void forceLoadArenaChunks(ServerLevel level) {
        int[][] centers = {
                {100, 100}, {200, 200}, {214, 200}, {400, 400},
                {600, 600}, {900, 900}, {1000, 1000}, {1100, 1100},
                {1200, 1200}, {1300, 1300}, {1400, 1400}
        };
        for (int[] c : centers) {
            int cx = c[0] >> 4;
            int cz = c[1] >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
        }
        warmArenaEntityTicking(level,
                new BlockPos(1100, 100, 1100),
                new BlockPos(1104, 100, 1100),
                new BlockPos(1200, 100, 1200),
                new BlockPos(1300, 100, 1300),
                new BlockPos(1402, 100, 1400));
    }

    /**
     * Synchronously generates the 5x5 chunk neighborhood required for {@code TicketType.FORCED}
     * (level 31) to promote each position to {@code ENTITY_TICKING} before tick 5, preventing
     * standalone scenario runs from observing {@code Visibility.HIDDEN} entity sections.
     */
    private static void warmArenaEntityTicking(ServerLevel level, BlockPos... entityPositions) {
        boolean anyPending = false;
        for (BlockPos p : entityPositions) {
            if (!level.isPositionEntityTicking(p)) {
                anyPending = true;
                int cx = p.getX() >> 4;
                int cz = p.getZ() >> 4;
                level.setChunkForced(cx, cz, true);
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        level.getChunk(cx + dx, cz + dz);
                    }
                }
            }
        }
        if (anyPending) {
            level.getChunkSource().tick(() -> true, false);
            for (int i = 0; i < 2000; i++) {
                boolean did = level.getChunkSource().pollTask() | level.getServer().pollTask();
                if (!did) {
                    break;
                }
            }
        }
    }

    public static void runMain(String name, MinecraftServer server, ServerLevel level,
                               ScenarioContext ctx, long seed) {
        switch (name) {
            case "s01_living_hurt" -> runS01LivingHurt(level, ctx);
            case "s02_destroy_block" -> runS02DestroyBlock(server, level, ctx);
            case "s03_itemstack_caps" -> runS03ItemStackCaps(ctx);
            case "s04_explosion" -> runS04Explosion(level, ctx, seed);
            case "s05_commands" -> runS05Commands(server, ctx);
            case "s06_anvil_menu" -> runS06AnvilMenu(server, level, ctx);
            case "s07_custom_payload_network" -> runS07CustomPayloadNetwork(server, level, ctx);
            case "s08_friendly_byte_buf" -> runS08FriendlyByteBuf(ctx);
            case "s09_block_entity_save_reload" -> runS09SavePhase(server, level, ctx);
            case "s10_crop_random_tick" -> runS10CropRandomTick(level, ctx);
            case "s11_loot_table" -> runS11LootTable(server, level, ctx);
            case "s12_tags" -> runS12Tags(ctx);
            case "s12b_registry_codecs" -> runS12bRegistryCodecs(ctx);
            case "s13_furnace_brewing_hopper" -> runS13FurnaceBrewingHopper(level, ctx);
            case "s14_entities_sleep_dimension" -> runS14EntitiesSleepDimension(server, level, ctx);
            case "s15_items_recipes_chunk" -> runS15ItemsRecipesChunk(level, ctx);
            case "s15b_structures_fix" -> runS15bStructuresFix(ctx);
            case "s16_reach_server" -> runS16ReachServer(server, level, ctx);
            case "s17_looting_modifier" -> runS17LootingModifier(level, ctx);
            case "s18_projectile_impact" -> runS18ProjectileImpact(level, ctx);
            case "s19_animal_breeding" -> runS19AnimalBreeding(level, ctx);
            case "s20_persistent_entity_add" -> runS20PersistentEntityAdd(level, ctx);
            case "s21_player_break_speed" -> runS21PlayerBreakSpeed(server, level, ctx);
            case "s22_bow_release" -> runS22BowRelease(server, level, ctx);
            case "s23_item_pickup" -> runS23ItemPickup(server, level, ctx);
            case "s24_explosion_detonate" -> runS24ExplosionDetonate(server, level, ctx);
            case "s25_crop_growth_speed" -> runS25CropGrowthSpeed(level, ctx);
            case "s26_living_drops" -> runS26LivingDrops(server, level, ctx);
            case "s27_living_fall" -> runS27LivingFall(server, level, ctx);
            case "s28_mob_effect_added" -> runS28MobEffectAdded(level, ctx);
            case "s29_item_use_finish" -> runS29ItemUseFinish(server, level, ctx);
            case "s30_player_projectile" -> runS30PlayerProjectile(server, level, ctx);
            case "s31_level_explode" -> runS31LevelExplode(level, ctx);
            case "s32_distance_forced_ticket" -> runS32DistanceForcedTicket(level, ctx);
            case "s33_cat_spawner" -> runS33CatSpawner(level, ctx);
            case "s34_phantom_spawner" -> runS34PhantomSpawner(server, level, ctx);
            case "s35_start_attacking" -> runS35StartAttacking(server, level, ctx);
            case "s36_chunk_save_event" -> runS36ChunkSaveEvent(level, ctx);
            case "s37_player_login" -> runS37PlayerLogin(server, level, ctx);
            case "s38_living_breathe" -> runS38LivingBreathe(level, ctx);
            case "s39_ranged_bow" -> runS39RangedBow(level, ctx);
            case "s40_entity_fluid" -> runS40EntityFluid(level, ctx);
            case "s41_chest_set_state" -> runS41ChestSetState(level, ctx);
            case "s42_potion_brewing" -> runS42PotionBrewing(ctx);
            case "s43_blocks_rails" -> runS43BlocksRails(ctx);
            case "s44_level_get_chunk" -> runS44LevelGetChunk(level, ctx);
        case "s45_base_spawner" -> runS45BaseSpawner(server, level, ctx);
        case "s46_level_set_block" -> runS46LevelSetBlock(level, ctx);
        case "s47_natural_spawner" -> runS47NaturalSpawner(level, ctx);
        case "s48_structure_template" -> runS48StructureTemplate(level, ctx);
            default -> {
                QuestionScenario qs = QuestionScenarioRegistry.get(name);
                if (qs == null) {
                    throw new IllegalArgumentException("Unknown scenario: " + name);
                }
                runQuestionScenario(qs, server, level, ctx, seed);
            }
        }
    }

    private static void runQuestionScenario(QuestionScenario qs, MinecraftServer server, ServerLevel level,
                                            ScenarioContext ctx, long seed) {
        QuestionArena.ensureArenaLoaded(level, qs.arenaPositions());
        QuestionArena.clearArena(level);
        QuestionArena.resetEntityIdCounterForQuestion(qs.questionId());
        TestHooks.reset();
        level.random.setSeed(seed);
        try {
            qs.run(server, level, ctx, seed);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("QuestionScenario " + qs.questionId() + " failed", e);
        } finally {
            try {
                qs.cleanup(server, level);
            } finally {
                TestHooks.reset();
                QuestionArena.clearArena(level);
            }
        }
    }

    public static void runReload(String name, MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        if ("s09_block_entity_save_reload".equals(name)) {
            runS09ReloadPhase(level, ctx);
        } else {
            throw new IllegalArgumentException("Scenario has no reload phase: " + name);
        }
    }

    // -------------------------------------------------------------------------
    // S01: net.minecraft.world.entity.LivingEntity#m_6475_ (actuallyHurt)
    // -------------------------------------------------------------------------
    private static void runS01LivingHurt(ServerLevel level, ScenarioContext ctx) {
        final UUID[] activeUuid = new UUID[1];
        final String[] mode = new String[1];

        Consumer<LivingHurtEvent> hurtListener = event -> {
            if (activeUuid[0] == null || !activeUuid[0].equals(event.getEntity().getUUID())) {
                return;
            }
            float in = event.getAmount();
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.addProperty("entity", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
            data.addProperty("uuid", event.getEntity().getUUID().toString());
            data.addProperty("source", event.getSource().getMsgId());
            data.addProperty("amountIn", NbtJson.f(in));
            data.addProperty("healthBefore", NbtJson.f(event.getEntity().getHealth()));
            data.addProperty("absorptionBefore", NbtJson.f(event.getEntity().getAbsorptionAmount()));
            if ("modify_both".equals(mode[0])) {
                event.setAmount(7.0f);
            } else if ("cancel_hurt".equals(mode[0])) {
                event.setCanceled(true);
            } else if ("zero_hurt".equals(mode[0])) {
                event.setAmount(0.0f);
            }
            data.addProperty("amountOut", NbtJson.f(event.getAmount()));
            data.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("LivingHurtEvent", data);
        };

        Consumer<LivingDamageEvent> damageListener = event -> {
            if (activeUuid[0] == null || !activeUuid[0].equals(event.getEntity().getUUID())) {
                return;
            }
            float in = event.getAmount();
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.addProperty("entity", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
            data.addProperty("uuid", event.getEntity().getUUID().toString());
            data.addProperty("source", event.getSource().getMsgId());
            data.addProperty("amountIn", NbtJson.f(in));
            data.addProperty("healthBefore", NbtJson.f(event.getEntity().getHealth()));
            data.addProperty("absorptionBefore", NbtJson.f(event.getEntity().getAbsorptionAmount()));
            if ("modify_both".equals(mode[0])) {
                event.setAmount(5.5f);
            } else if ("cancel_damage".equals(mode[0])) {
                event.setCanceled(true);
            }
            data.addProperty("amountOut", NbtJson.f(event.getAmount()));
            data.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("LivingDamageEvent", data);
        };

        MinecraftForge.EVENT_BUS.addListener(hurtListener);
        MinecraftForge.EVENT_BUS.addListener(damageListener);
        List<Pig> spawned = new ArrayList<>();
        try {
            String[] cases = {"modify_both", "cancel_hurt", "zero_hurt", "cancel_damage", "armored_resistance"};
            for (int i = 0; i < cases.length; i++) {
                String c = cases[i];
                Pig pig = EntityType.PIG.create(level);
                pig.setPos(100.5 + i * 2.0, 100.0, 100.5);
                pig.setNoGravity(true);
                pig.setNoAi(true);
                pig.setYRot(0.0f);
                pig.setXRot(0.0f);
                if ("modify_both".equals(c)) {
                    pig.setAbsorptionAmount(1.0f);
                } else if ("armored_resistance".equals(c)) {
                    var armorAttr = pig.getAttribute(Attributes.ARMOR);
                    if (armorAttr != null) {
                        armorAttr.setBaseValue(10.0);
                    }
                    pig.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 1));
                }
                level.addFreshEntity(pig);
                spawned.add(pig);

                activeUuid[0] = pig.getUUID();
                mode[0] = c;
                pig.invulnerableTime = 0;
                boolean returned = "armored_resistance".equals(c)
                        ? pig.hurt(level.damageSources().cactus(), 10.0f)
                        : pig.hurt(level.damageSources().generic(), 4.0f);

                JsonObject ret = new JsonObject();
                ret.addProperty("case", c);
                ret.addProperty("returned", returned);
                ret.addProperty("healthAfter", NbtJson.f(pig.getHealth()));
                ret.addProperty("absorptionAfter", NbtJson.f(pig.getAbsorptionAmount()));
                ctx.recordReturn("LivingEntity.hurt", ret);

                JsonObject snap = NbtJson.entitySnapshot(pig);
                snap.addProperty("case", c);
                ctx.recordEntityNbt("Pig", snap);
            }
        } finally {
            activeUuid[0] = null;
            MinecraftForge.EVENT_BUS.unregister(hurtListener);
            MinecraftForge.EVENT_BUS.unregister(damageListener);
            spawned.forEach(Entity::discard);
        }
    }

    // -------------------------------------------------------------------------
    // S02: net.minecraft.server.level.ServerPlayerGameMode#m_9280_ (destroyBlock)
    // -------------------------------------------------------------------------
    private static void runS02DestroyBlock(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000002"), "VerifierPlayer02"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(200.5, 101.0, 200.5);

        final BlockPos[] watchPos = new BlockPos[1];
        final String[] caseName = new String[1];
        final boolean[] cancelBreak = new boolean[1];
        final int[] expOverride = new int[]{-1};

        Consumer<BlockEvent.BreakEvent> breakListener = event -> {
            if (watchPos[0] == null || !watchPos[0].equals(event.getPos())) {
                return;
            }
            int expIn = event.getExpToDrop();
            if (cancelBreak[0]) {
                event.setCanceled(true);
            } else if (expOverride[0] >= 0) {
                event.setExpToDrop(expOverride[0]);
            }
            JsonObject data = new JsonObject();
            data.addProperty("case", caseName[0]);
            data.add("pos", NbtJson.pos(event.getPos()));
            data.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
            data.addProperty("player", event.getPlayer().getGameProfile().getName());
            data.addProperty("expIn", expIn);
            data.addProperty("expOut", event.getExpToDrop());
            data.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("BlockEvent.BreakEvent", data);
        };

        Consumer<PlayerDestroyItemEvent> destroyItemListener = event -> {
            if (event.getEntity() != player) {
                return;
            }
            JsonObject data = new JsonObject();
            data.addProperty("case", caseName[0]);
            data.addProperty("hand", event.getHand() == null ? "null" : event.getHand().name());
            data.add("original", NbtJson.itemStack(event.getOriginal()));
            ctx.recordEvent("PlayerDestroyItemEvent", data);
        };

        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> {
            JsonObject data = NbtJson.fromMap(fields);
            data.addProperty("case", caseName[0]);
            ctx.recordEvent(hookName, data);
        });
        MinecraftForge.EVENT_BUS.addListener(breakListener);
        MinecraftForge.EVENT_BUS.addListener(destroyItemListener);

        try {
            // Prepare flat support floor so drops do not fall away
            for (int x = 198; x <= 218; x++) {
                for (int z = 198; z <= 202; z++) {
                    level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                    level.setBlock(new BlockPos(x, 100, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }

            // Case A: Survival, BreakEvent canceled
            runS02Case(level, player, ctx, new BlockPos(200, 100, 200), "A_break_event_cancel",
                    GameType.SURVIVAL, new ItemStack(TestMod.TEST_BREAK_TOOL.get()),
                    watchPos, caseName, cancelBreak, expOverride, true, -1, false, true, false);

            // Case B: Survival, onBlockStartBreak returns true (cancels break)
            runS02Case(level, player, ctx, new BlockPos(202, 100, 200), "B_start_break_cancel",
                    GameType.SURVIVAL, new ItemStack(TestMod.TEST_BREAK_TOOL.get()),
                    watchPos, caseName, cancelBreak, expOverride, false, 5, true, true, false);

            // Case C: Survival, full harvest + exp=11 (splits into distinct orbs 7+3+1 so merge cannot happen)
            ItemStack damagedTool = new ItemStack(TestMod.TEST_BREAK_TOOL.get());
            damagedTool.setDamageValue(2);
            runS02Case(level, player, ctx, new BlockPos(204, 100, 200), "C_survival_harvest_order_exp",
                    GameType.SURVIVAL, damagedTool,
                    watchPos, caseName, cancelBreak, expOverride, false, 11, false, true, false);

            // Case D: Survival, canHarvestBlock returns false even with Iron Pickaxe
            runS02Case(level, player, ctx, new BlockPos(206, 100, 200), "D_can_harvest_false_iron_pick",
                    GameType.SURVIVAL, new ItemStack(Items.IRON_PICKAXE),
                    watchPos, caseName, cancelBreak, expOverride, false, 0, false, false, false);

            // Case E: Survival, tool at last durability breaks -> PlayerDestroyItemEvent before removeBlock
            ItemStack almostBroken = new ItemStack(TestMod.TEST_BREAK_TOOL.get());
            almostBroken.setDamageValue(9);
            runS02Case(level, player, ctx, new BlockPos(208, 100, 200), "E_tool_breaks_destroy_item_event",
                    GameType.SURVIVAL, almostBroken,
                    watchPos, caseName, cancelBreak, expOverride, false, 0, false, true, false);

            // Case F: Survival, onDestroyedByPlayer returns false -> skips destroy/playerDestroy/popExperience
            runS02Case(level, player, ctx, new BlockPos(210, 100, 200), "F_on_destroyed_returns_false",
                    GameType.SURVIVAL, new ItemStack(TestMod.TEST_BREAK_TOOL.get()),
                    watchPos, caseName, cancelBreak, expOverride, false, 7, false, true, true);

            // Case G1: Creative mode, normal break -> removeBlock(pos, false), no mineBlock/canHarvest/xp
            runS02Case(level, player, ctx, new BlockPos(212, 100, 200), "G1_creative_remove",
                    GameType.CREATIVE, new ItemStack(TestMod.TEST_BREAK_TOOL.get()),
                    watchPos, caseName, cancelBreak, expOverride, false, 13, false, true, false);

            // Case G2: Creative mode, onDestroyedByPlayer returns false -> block stays, destroy skipped
            runS02Case(level, player, ctx, new BlockPos(214, 100, 200), "G2_creative_on_destroyed_false",
                    GameType.CREATIVE, new ItemStack(TestMod.TEST_BREAK_TOOL.get()),
                    watchPos, caseName, cancelBreak, expOverride, false, 0, false, true, true);
        } finally {
            watchPos[0] = null;
            MinecraftForge.EVENT_BUS.unregister(breakListener);
            MinecraftForge.EVENT_BUS.unregister(destroyItemListener);
            TestHooks.reset();
            clearRegionEntities(level, new AABB(195, 95, 195, 220, 110, 205));
        }
    }

    private static void runS02Case(ServerLevel level, ServerPlayer player, ScenarioContext ctx,
                                   BlockPos pos, String cName, GameType gameType, ItemStack tool,
                                   BlockPos[] watchPos, String[] caseName, boolean[] cancelBreak, int[] expOverride,
                                   boolean doCancelBreak, int setExp, boolean startBreakCancel,
                                   Boolean canHarvest, boolean onDestroyedFalse) {
        AABB box = new AABB(pos).inflate(4.0);
        clearRegionEntities(level, box);
        level.setBlock(pos, TestMod.TEST_BREAK_BLOCK.get().defaultBlockState(), 3);
        player.gameMode.changeGameModeForPlayer(gameType);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        player.setPos(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);

        watchPos[0] = pos;
        caseName[0] = cName;
        cancelBreak[0] = doCancelBreak;
        expOverride[0] = setExp;
        TestHooks.onBlockStartBreakCancel = startBreakCancel;
        TestHooks.canHarvestOverride = canHarvest;
        TestHooks.onDestroyedByPlayerReturnsFalse = onDestroyedFalse;

        boolean returned = player.gameMode.destroyBlock(pos);

        JsonObject ret = new JsonObject();
        ret.addProperty("case", cName);
        ret.addProperty("returned", returned);
        ret.add("mainHandAfter", NbtJson.itemStack(player.getMainHandItem()));
        ctx.recordReturn("ServerPlayerGameMode.destroyBlock", ret);

        JsonObject blockSnap = NbtJson.blockState(pos, level.getBlockState(pos), level.getBlockEntity(pos));
        blockSnap.addProperty("case", cName);
        ctx.recordBlockNbt("after_destroyBlock", blockSnap);

        recordSortedDropsAndOrbs(level, box, ctx, cName);
        clearRegionEntities(level, box);
    }

    // -------------------------------------------------------------------------
    // S03: net.minecraft.world.item.ItemStack (superclass, ctors, caps, save, copy, equality)
    // -------------------------------------------------------------------------
    private static void runS03ItemStackCaps(ScenarioContext ctx) {
        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> ctx.recordEvent(hookName, NbtJson.fromMap(fields)));
        try {
            // Deterministic registry snapshot verifying Forge registries & testmod registrations
            recordRegistrySnapshot(ctx, "blocks", ForgeRegistries.BLOCKS);
            recordRegistrySnapshot(ctx, "items", ForgeRegistries.ITEMS);
            recordRegistrySnapshot(ctx, "block_entity_types", ForgeRegistries.BLOCK_ENTITY_TYPES);

            JsonObject meta = new JsonObject();
            meta.addProperty("superclass", ItemStack.class.getSuperclass().getName());
            meta.addProperty("extendsCapabilityProvider", CapabilityProvider.class.isAssignableFrom(ItemStack.class));
            ctx.recordReturn("ItemStack.classHierarchy", meta);

            // Vanilla stack without caps: exercise all public constructors
            Holder<Item> holder = BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND_SWORD);
            ItemStack c1 = new ItemStack(Items.DIAMOND_SWORD);
            ItemStack c2 = new ItemStack(Items.DIAMOND_SWORD, 1);
            ItemStack c3 = new ItemStack(holder);
            ItemStack c4 = new ItemStack(holder, 1);
            ItemStack c5 = new ItemStack(Items.DIAMOND_SWORD, 1, null);
            ItemStack cEmpty = ItemStack.EMPTY;

            c2.setDamageValue(5);
            c2.setHoverName(Component.literal("VerifierSword"));
            CompoundTag vanillaSaved = c2.save(new CompoundTag());
            ItemStack vanillaCopied = c2.copy();
            ItemStack vanillaLoaded = ItemStack.of(vanillaSaved);

            JsonObject vanillaRes = new JsonObject();
            vanillaRes.addProperty("allCapsCompatible",
                    c1.areCapsCompatible(c1) && c2.areCapsCompatible(c2) && c3.areCapsCompatible(c3)
                            && c4.areCapsCompatible(c4) && c5.areCapsCompatible(c5) && cEmpty.areCapsCompatible(cEmpty));
            vanillaRes.addProperty("noForgeCapsKey", !vanillaSaved.contains("ForgeCaps"));
            vanillaRes.addProperty("copySameTags", ItemStack.isSameItemSameTags(c2, vanillaCopied));
            vanillaRes.addProperty("loadedSameTags", ItemStack.isSameItemSameTags(c2, vanillaLoaded));
            vanillaRes.addProperty("emptyCopyIsEmpty", cEmpty.copy() == ItemStack.EMPTY);
            vanillaRes.addProperty("ofEmptyIsEmpty", ItemStack.of(new CompoundTag()).isEmpty());
            vanillaRes.add("saved", NbtJson.toJson(vanillaSaved));
            vanillaRes.add("copiedSaved", NbtJson.toJson(vanillaCopied.save(new CompoundTag())));
            vanillaRes.add("loadedSaved", NbtJson.toJson(vanillaLoaded.save(new CompoundTag())));
            ctx.recordItemNbt("vanilla_no_caps", vanillaRes);

            // Custom item WITH capability (initCapabilities + ForgeCaps)
            TestHooks.capItemDamageable = false;
            TestHooks.defaultItemCapValue = 11;
            ItemStack capStack = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1);
            int initialVal = readCounter(capStack);
            writeCounter(capStack, 42);
            CompoundTag capSaved = capStack.save(new CompoundTag());
            ItemStack capCopied = capStack.copy();
            int copiedValBefore = readCounter(capCopied);
            boolean sameBeforeMutate = ItemStack.isSameItemSameTags(capStack, capCopied);
            writeCounter(capCopied, 99);
            int origValAfter = readCounter(capStack);
            int copiedValAfter = readCounter(capCopied);
            boolean sameAfterMutate = ItemStack.isSameItemSameTags(capStack, capCopied);

            ItemStack capLoaded = ItemStack.of(capSaved);
            int loadedVal = readCounter(capLoaded);
            boolean sameWithLoaded = ItemStack.isSameItemSameTags(capStack, capLoaded);

            // 3-arg constructor with explicit capNBT
            CompoundTag customCapNbt = new CompoundTag();
            CompoundTag parentTag = new CompoundTag();
            parentTag.putInt("counter", 88);
            customCapNbt.put("Parent", parentTag);
            ItemStack capThreeArg = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1, customCapNbt);
            int threeArgVal = readCounter(capThreeArg);

            // deserializeNBT on fresh stack
            ItemStack capDeser = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1);
            capDeser.deserializeNBT(capSaved);
            int deserVal = readCounter(capDeser);

            JsonObject capRes = new JsonObject();
            capRes.addProperty("initialVal", initialVal);
            capRes.addProperty("copiedValBefore", copiedValBefore);
            capRes.addProperty("sameBeforeMutate", sameBeforeMutate);
            capRes.addProperty("origValAfter", origValAfter);
            capRes.addProperty("copiedValAfter", copiedValAfter);
            capRes.addProperty("sameAfterMutate", sameAfterMutate);
            capRes.addProperty("loadedVal", loadedVal);
            capRes.addProperty("sameWithLoaded", sameWithLoaded);
            capRes.addProperty("threeArgVal", threeArgVal);
            capRes.addProperty("deserVal", deserVal);
            capRes.add("capSaved", NbtJson.toJson(capSaved));
            capRes.add("threeArgSaved", NbtJson.toJson(capThreeArg.save(new CompoundTag())));
            ctx.recordItemNbt("custom_with_caps", capRes);

            // isDamageable(this) in both 3-arg ctor and CompoundTag ctor
            TestHooks.capItemDamageable = true;
            ItemStack dmgCtorStack = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1);
            CompoundTag rawTagWithoutDamage = new CompoundTag();
            rawTagWithoutDamage.putString("id", "rotcennoc_testmod:test_cap_item");
            rawTagWithoutDamage.putByte("Count", (byte) 1);
            ItemStack dmgNbtStack = ItemStack.of(rawTagWithoutDamage);

            JsonObject dmgRes = new JsonObject();
            dmgRes.add("ctorSaved", NbtJson.toJson(dmgCtorStack.save(new CompoundTag())));
            dmgRes.add("nbtCtorSaved", NbtJson.toJson(dmgNbtStack.save(new CompoundTag())));
            ctx.recordItemNbt("is_damageable_ctors", dmgRes);
        } finally {
            TestHooks.reset();
        }
    }

    // -------------------------------------------------------------------------
    // S04: net.minecraft.world.level.Explosion
    // -------------------------------------------------------------------------
    private static void runS04Explosion(ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos center = new BlockPos(400, 100, 400);
        BlockPos posDrop = new BlockPos(401, 100, 400);
        BlockPos posNoDrop = new BlockPos(399, 100, 400);
        AABB box = new AABB(center).inflate(6.0);

        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(center.offset(dx, -2, dz), Blocks.BEDROCK.defaultBlockState(), 3);
                level.setBlock(center.offset(dx, -1, dz), Blocks.BEDROCK.defaultBlockState(), 3);
                for (int dy = 0; dy <= 5; dy++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        clearRegionEntities(level, box);
        level.setBlock(posDrop, TestMod.TEST_EXPLODE_BLOCK.get().defaultBlockState(), 3);
        level.setBlock(posNoDrop, TestMod.TEST_EXPLODE_BLOCK.get().defaultBlockState(), 3);

        TestHooks.reset();
        TestHooks.setExplodeDropOverride(posDrop, true);
        TestHooks.setExplodeDropOverride(posNoDrop, false);
        TestHooks.setSink((hookName, fields) -> ctx.recordEvent(hookName, NbtJson.fromMap(fields)));

        Pig exploder = EntityType.PIG.create(level);
        exploder.setPos(400.5, 105.0, 400.5);
        exploder.setNoGravity(true);
        exploder.setNoAi(true);
        exploder.setYRot(0.0f);
        exploder.setXRot(0.0f);
        level.addFreshEntity(exploder);

        Pig pigKeep = EntityType.PIG.create(level);
        pigKeep.setPos(400.5, 100.0, 404.5);
        pigKeep.setNoGravity(true);
        pigKeep.setNoAi(true);
        pigKeep.setYRot(0.0f);
        pigKeep.setXRot(0.0f);
        level.addFreshEntity(pigKeep);

        Pig pigRemoved = EntityType.PIG.create(level);
        pigRemoved.setPos(400.5, 100.0, 396.5);
        pigRemoved.setNoGravity(true);
        pigRemoved.setNoAi(true);
        pigRemoved.setYRot(0.0f);
        pigRemoved.setXRot(0.0f);
        level.addFreshEntity(pigRemoved);

        // Fix level.random seed so Explosion.explode() ray attenuation is 100% deterministic.
        level.random.setSeed(seed + 404L);

        Explosion explosion = new Explosion(level, exploder, null, null,
                400.5, 100.5, 400.5, 4.0f, false, Explosion.BlockInteraction.DESTROY);

        JsonObject ctorInfo = new JsonObject();
        Vec3 expPos = explosion.getPosition();
        ctorInfo.add("position", expPos == null ? JsonNull.INSTANCE : NbtJson.vec3(expPos));
        Entity expSrc = explosion.getExploder();
        ctorInfo.addProperty("exploderIsSource", expSrc == exploder);
        ctorInfo.addProperty("exploderType", expSrc == null ? "null"
                : BuiltInRegistries.ENTITY_TYPE.getKey(expSrc.getType()).toString());
        ctx.recordReturn("Explosion.getters", ctorInfo);

        Consumer<ExplosionEvent.Detonate> detonateListener = event -> {
            if (event.getExplosion() != explosion) {
                return;
            }
            List<BlockPos> sortedBlocks = new ArrayList<>(event.getAffectedBlocks());
            sortedBlocks.sort(Comparator.comparingInt((BlockPos bp) -> bp.getX())
                    .thenComparingInt(bp -> bp.getY())
                    .thenComparingInt(bp -> bp.getZ()));
            JsonArray affectedBlocks = new JsonArray();
            for (BlockPos bp : sortedBlocks) {
                if (bp.equals(posDrop) || bp.equals(posNoDrop)) {
                    affectedBlocks.add(NbtJson.pos(bp));
                }
            }
            JsonArray affectedEntities = new JsonArray();
            event.getAffectedEntities().stream()
                    .sorted(Comparator.comparingDouble((Entity e) -> e.getX()).thenComparingDouble(e -> e.getZ()))
                    .forEach(e -> {
                        JsonObject eo = new JsonObject();
                        eo.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
                        eo.addProperty("uuid", e.getUUID().toString());
                        eo.addProperty("isKeep", e == pigKeep);
                        eo.addProperty("isRemoved", e == pigRemoved);
                        affectedEntities.add(eo);
                    });
            boolean removedOk = event.getAffectedEntities().remove(pigRemoved);
            JsonObject data = new JsonObject();
            data.addProperty("totalAffectedBlocks", event.getAffectedBlocks().size());
            data.add("trackedBlocks", affectedBlocks);
            data.add("affectedEntities", affectedEntities);
            data.addProperty("removedPigRemoved", removedOk);
            ctx.recordEvent("ExplosionEvent.Detonate", data);
        };

        MinecraftForge.EVENT_BUS.addListener(detonateListener);
        try {
            explosion.explode();
            level.random.setSeed(seed + 405L);
            explosion.finalizeExplosion(false);

            JsonObject dropState = NbtJson.blockState(posDrop, level.getBlockState(posDrop), null);
            dropState.addProperty("label", "posDrop");
            ctx.recordBlockNbt("after_explosion", dropState);

            JsonObject noDropState = NbtJson.blockState(posNoDrop, level.getBlockState(posNoDrop), null);
            noDropState.addProperty("label", "posNoDrop");
            ctx.recordBlockNbt("after_explosion", noDropState);

            JsonObject keepSnap = NbtJson.entitySnapshot(pigKeep);
            keepSnap.addProperty("role", "keep");
            ctx.recordEntityNbt("ExplosionPig", keepSnap);

            JsonObject remSnap = NbtJson.entitySnapshot(pigRemoved);
            remSnap.addProperty("role", "removed");
            ctx.recordEntityNbt("ExplosionPig", remSnap);

            recordSortedDropsAndOrbs(level, box, ctx, "explosion_drops");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(detonateListener);
            TestHooks.reset();
            exploder.discard();
            pigKeep.discard();
            pigRemoved.discard();
            clearRegionEntities(level, box);
        }
    }

    // -------------------------------------------------------------------------
    // S05: net.minecraft.commands.Commands#m_242674_ (performCommand)
    // -------------------------------------------------------------------------
    private static void runS05Commands(MinecraftServer server, ScenarioContext ctx) {
        final String[] mode = new String[1];
        CommandSourceStack source = server.createCommandSourceStack().withSuppressedOutput();
        var dispatcher = server.getCommands().getDispatcher();

        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> {
            JsonObject data = NbtJson.fromMap(fields);
            data.addProperty("case", mode[0]);
            ctx.recordEvent(hookName, data);
        });

        Consumer<CommandEvent> cmdListener = event -> {
            String raw = event.getParseResults().getReader().getString();
            if (!raw.startsWith("rotcennoc_echo")) {
                return;
            }
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.addProperty("rawInput", raw);
            if ("redirect".equals(mode[0])) {
                event.setParseResults(dispatcher.parse("rotcennoc_echo redirected", source));
            } else if ("cancel_ok".equals(mode[0])) {
                event.setCanceled(true);
            } else if ("cancel_syntax_exc".equals(mode[0])) {
                event.setCanceled(true);
                event.setException(CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create());
            } else if ("cancel_error".equals(mode[0])) {
                event.setCanceled(true);
                event.setException(new VerifierCommandError("verifier_unchecked_error"));
            }
            data.addProperty("afterInput", event.getParseResults().getReader().getString());
            data.addProperty("canceled", event.isCanceled());
            data.addProperty("exception", event.getException() == null ? "null" : event.getException().getClass().getName());
            ctx.recordEvent("CommandEvent", data);
        };

        MinecraftForge.EVENT_BUS.addListener(cmdListener);
        try {
            // Case A: normal execution
            mode[0] = "normal";
            runCommandCase(server, source, ctx, "normal", "rotcennoc_echo hello");

            // Case B: CommandEvent replaces ParseResults
            mode[0] = "redirect";
            runCommandCase(server, source, ctx, "redirect", "rotcennoc_echo original");

            // Case C: CommandEvent cancels without exception -> returns 1
            mode[0] = "cancel_ok";
            runCommandCase(server, source, ctx, "cancel_ok", "rotcennoc_echo blocked");

            // Case D: CommandEvent cancels with checked CommandSyntaxException -> caught by performCommand, returns 0
            mode[0] = "cancel_syntax_exc";
            runCommandCase(server, source, ctx, "cancel_syntax_exc", "rotcennoc_echo syntax_fail");

            // Case E: CommandEvent cancels with Error -> Throwables.throwIfUnchecked rethrows out of performCommand
            mode[0] = "cancel_error";
            runCommandCase(server, source, ctx, "cancel_error", "rotcennoc_echo unchecked_fail");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(cmdListener);
            TestHooks.reset();
        }
    }

    private static void runCommandCase(MinecraftServer server, CommandSourceStack source, ScenarioContext ctx,
                                       String cName, String command) {
        ParseResults<CommandSourceStack> parsed = server.getCommands().getDispatcher().parse(command, source);
        JsonObject ret = new JsonObject();
        ret.addProperty("case", cName);
        try {
            int result = server.getCommands().performCommand(parsed, command);
            ret.addProperty("returned", result);
            ret.add("thrown", JsonNull.INSTANCE);
        } catch (VerifierCommandError err) {
            ret.add("returned", JsonNull.INSTANCE);
            ret.addProperty("thrown", err.getClass().getSimpleName() + ":" + err.getMessage());
        }
        ctx.recordReturn("Commands.performCommand", ret);
    }

    private static final class VerifierCommandError extends Error {
        VerifierCommandError(String message) {
            super(message);
        }
    }

    // -------------------------------------------------------------------------
    // S06: net.minecraft.world.inventory.AnvilMenu#m_6640_ (createResult)
    // -------------------------------------------------------------------------
    private static void runS06AnvilMenu(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000006"), "VerifierPlayer06"));
        RecordingPacketListener.attach(server, player, ctx, false);
        BlockPos anvilPos = new BlockPos(600, 100, 600);
        level.setBlock(anvilPos, Blocks.ANVIL.defaultBlockState(), 3);

        final String[] mode = new String[1];
        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> {
            JsonObject data = NbtJson.fromMap(fields);
            data.addProperty("case", mode[0]);
            ctx.recordEvent(hookName, data);
        });

        Consumer<AnvilUpdateEvent> anvilListener = event -> {
            if (event.getPlayer() != player) {
                return;
            }
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.addProperty("leftItem", BuiltInRegistries.ITEM.getKey(event.getLeft().getItem()).toString());
            data.addProperty("rightItem", BuiltInRegistries.ITEM.getKey(event.getRight().getItem()).toString());
            data.addProperty("name", event.getName() == null ? "" : event.getName());
            if ("custom_output".equals(mode[0]) && event.getRight().is(Items.DIAMOND)) {
                ItemStack out = new ItemStack(Items.DIAMOND_SWORD);
                out.setHoverName(Component.literal("EventOutput"));
                event.setOutput(out);
                event.setCost(7);
                event.setMaterialCost(1);
            } else if ("cancel_anvil".equals(mode[0]) && event.getRight().is(Items.IRON_INGOT)) {
                event.setCanceled(true);
            }
            data.addProperty("canceled", event.isCanceled());
            data.addProperty("cost", event.getCost());
            data.addProperty("materialCost", event.getMaterialCost());
            data.add("output", NbtJson.itemStack(event.getOutput()));
            ctx.recordEvent("AnvilUpdateEvent", data);
        };

        MinecraftForge.EVENT_BUS.addListener(anvilListener);
        try {
            // Case A: AnvilUpdateEvent overrides output & cost
            mode[0] = "custom_output";
            AnvilMenu menuA = new AnvilMenu(1, player.getInventory(), ContainerLevelAccess.create(level, anvilPos));
            menuA.getSlot(0).set(new ItemStack(Items.IRON_SWORD));
            menuA.getSlot(1).set(new ItemStack(Items.DIAMOND));
            menuA.setItemName("ForgedBlade");
            recordAnvilResult(ctx, "custom_output", menuA);

            // Case B: AnvilUpdateEvent cancels repair
            mode[0] = "cancel_anvil";
            AnvilMenu menuB = new AnvilMenu(2, player.getInventory(), ContainerLevelAccess.create(level, anvilPos));
            ItemStack dmgSword = new ItemStack(Items.IRON_SWORD);
            dmgSword.setDamageValue(50);
            menuB.getSlot(0).set(dmgSword);
            menuB.getSlot(1).set(new ItemStack(Items.IRON_INGOT));
            recordAnvilResult(ctx, "cancel_anvil", menuB);

            // Case C: isBookEnchantable rejects enchanted book on TestNoBookItem
            mode[0] = "no_book_enchant";
            AnvilMenu menuC = new AnvilMenu(3, player.getInventory(), ContainerLevelAccess.create(level, anvilPos));
            ItemStack sharpBook = EnchantedBookItem.createForEnchantment(
                    new EnchantmentInstance(Enchantments.SHARPNESS, 1));
            menuC.getSlot(0).set(new ItemStack(TestMod.TEST_NO_BOOK_SWORD.get()));
            menuC.getSlot(1).set(sharpBook.copy());
            recordAnvilResult(ctx, "no_book_enchant", menuC);

            // Case D: Control - normal Iron Sword + Sharpness I book
            mode[0] = "normal_book_enchant";
            AnvilMenu menuD = new AnvilMenu(4, player.getInventory(), ContainerLevelAccess.create(level, anvilPos));
            menuD.getSlot(0).set(new ItemStack(Items.IRON_SWORD));
            menuD.getSlot(1).set(sharpBook.copy());
            recordAnvilResult(ctx, "normal_book_enchant", menuD);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(anvilListener);
            TestHooks.reset();
            level.setBlock(anvilPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordAnvilResult(ScenarioContext ctx, String cName, AnvilMenu menu) {
        JsonObject out = new JsonObject();
        out.addProperty("case", cName);
        out.addProperty("cost", menu.getCost());
        out.addProperty("repairItemCountCost", menu.repairItemCountCost);
        out.add("result", NbtJson.itemStack(menu.getSlot(2).getItem()));
        ctx.recordReturn("AnvilMenu.createResult", out);
    }

    // -------------------------------------------------------------------------
    // S07: net.minecraft.server.network.ServerGamePacketListenerImpl#m_7423_ (handleCustomPayload)
    // -------------------------------------------------------------------------
    private static void runS07CustomPayloadNetwork(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000007"), "VerifierPlayer07"));
        RecordingPacketListener.attach(server, player, ctx, true);

        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> ctx.recordEvent(hookName, NbtJson.fromMap(fields)));
        try {
            Object[][] pings = {{1, "alpha"}, {2, "beta"}, {3, "THROW_SYNC"}};
            for (Object[] ping : pings) {
                int seq = (Integer) ping[0];
                String text = (String) ping[1];
                ServerboundCustomPayloadPacket inbound = TestNetwork.createServerboundPing(seq, text);

                JsonObject inData = new JsonObject();
                inData.addProperty("direction", "C2S");
                inData.addProperty("channelId", inbound.getIdentifier().toString());
                inData.addProperty("seq", seq);
                inData.addProperty("text", text);
                ctx.recordPacket("ServerboundCustomPayloadPacket", inData);

                JsonObject ret = new JsonObject();
                ret.addProperty("seq", seq);
                try {
                    player.connection.handleCustomPayload(inbound);
                    ret.add("thrown", JsonNull.INSTANCE);
                } catch (RuntimeException ex) {
                    ret.addProperty("thrown", ex.getClass().getName() + ":" + ex.getMessage());
                }
                ctx.recordReturn("ServerGamePacketListenerImpl.handleCustomPayload", ret);
            }
        } finally {
            TestHooks.reset();
        }
    }

    // -------------------------------------------------------------------------
    // S08: net.minecraft.network.FriendlyByteBuf#m_130055_/writeItemStack & m_130267_ (readItem)
    // -------------------------------------------------------------------------
    private static void runS08FriendlyByteBuf(ScenarioContext ctx) {
        TestHooks.reset();
        final String[] mode = new String[1];
        TestHooks.setSink((hookName, fields) -> {
            JsonObject data = NbtJson.fromMap(fields);
            data.addProperty("case", mode[0]);
            ctx.recordEvent(hookName, data);
        });
        try {
            ItemStack base = new ItemStack(TestMod.TEST_SHARE_TAG_ITEM.get(), 1);
            CompoundTag origTag = new CompoundTag();
            origTag.putInt("keep", 1);
            origTag.putInt("secret", 99);
            base.setTag(origTag);

            // Case A: ClientboundContainerSetSlotPacket uses writeItem (limitedTag=true) + readItem (readShareTag)
            mode[0] = "packet_limited_share_tag";
            TestHooks.shareTagItemDamageable = true;
            ClientboundContainerSetSlotPacket outPkt = new ClientboundContainerSetSlotPacket(0, 1, 5, base.copy());
            FriendlyByteBuf bufA = new FriendlyByteBuf(Unpooled.buffer());
            try {
                outPkt.write(bufA);
                byte[] wireBytes = new byte[bufA.readableBytes()];
                bufA.getBytes(bufA.readerIndex(), wireBytes);

                JsonObject pktRec = new JsonObject();
                pktRec.addProperty("case", mode[0]);
                pktRec.addProperty("wireLength", wireBytes.length);
                pktRec.addProperty("wireHex", HexFormat.of().formatHex(wireBytes));
                ctx.recordPacket("ClientboundContainerSetSlotPacket", pktRec);

                ClientboundContainerSetSlotPacket decodedPkt = new ClientboundContainerSetSlotPacket(bufA);
                JsonObject decoded = new JsonObject();
                decoded.addProperty("case", mode[0]);
                decoded.addProperty("containerId", decodedPkt.getContainerId());
                decoded.addProperty("slot", decodedPkt.getSlot());
                decoded.add("item", NbtJson.itemStack(decodedPkt.getItem()));
                ctx.recordItemNbt("decoded_limited", decoded);
            } finally {
                bufA.release();
            }

            // Case B: writeItemStack(stack, false) writes full tag (skips getShareTag)
            mode[0] = "write_full_tag_unlimited";
            TestHooks.shareTagItemDamageable = true;
            FriendlyByteBuf bufB = new FriendlyByteBuf(Unpooled.buffer());
            try {
                bufB.writeItemStack(base.copy(), false);
                byte[] wireBytes = new byte[bufB.readableBytes()];
                bufB.getBytes(bufB.readerIndex(), wireBytes);

                JsonObject pktRec = new JsonObject();
                pktRec.addProperty("case", mode[0]);
                pktRec.addProperty("wireLength", wireBytes.length);
                pktRec.addProperty("wireHex", HexFormat.of().formatHex(wireBytes));
                ctx.recordPacket("FriendlyByteBuf.writeItemStack", pktRec);

                ItemStack decodedB = bufB.readItem();
                JsonObject resB = new JsonObject();
                resB.addProperty("case", mode[0]);
                resB.add("item", NbtJson.itemStack(decodedB));
                ctx.recordItemNbt("decoded_unlimited", resB);
            } finally {
                bufB.release();
            }

            // Case C: isDamageable returns false -> tag omitted (tests item.isDamageable(stack) check)
            mode[0] = "not_damageable_omits_tag";
            TestHooks.shareTagItemDamageable = false;
            FriendlyByteBuf bufC = new FriendlyByteBuf(Unpooled.buffer());
            try {
                bufC.writeItem(base.copy());
                ItemStack decodedC = bufC.readItem();
                JsonObject resC = new JsonObject();
                resC.addProperty("case", mode[0]);
                resC.add("item", NbtJson.itemStack(decodedC));
                ctx.recordItemNbt("decoded_not_damageable", resC);
            } finally {
                bufC.release();
            }
        } finally {
            TestHooks.reset();
        }
    }

    // -------------------------------------------------------------------------
    // S09: net.minecraft.world.level.block.entity.BlockEntity#m_183515_ & m_142466_ (Save & Reload)
    // -------------------------------------------------------------------------
    private static void runS09SavePhase(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        level.setBlock(S09_BE_POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
        BlockEntity raw = level.getBlockEntity(S09_BE_POS);
        if (!(raw instanceof TestBlockEntity be)) {
            throw new IllegalStateException("Expected TestBlockEntity at " + S09_BE_POS + ", got " + raw);
        }
        be.setVanillaVal(123);
        be.getPersistentData().putString("verifier_note", "persisted_across_restart");
        be.getPersistentData().putInt("verifier_num", 456);
        be.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(77));
        be.setChanged();

        JsonObject pre = new JsonObject();
        pre.addProperty("phase", "pre_save");
        pre.addProperty("vanillaVal", be.getVanillaVal());
        pre.add("forgeData", NbtJson.toJson(be.getPersistentData()));
        pre.addProperty("capCounter", be.getCapability(TestCounterCapability.CAPABILITY)
                .map(TestCounterCapability.ITestCounter::getValue).orElse(-1));
        pre.add("fullNbt", NbtJson.toJson(be.saveWithFullMetadata()));
        ctx.recordBlockNbt("TestBlockEntity", pre);

        boolean saved = server.saveEverything(true, true, true);
        JsonObject saveRet = new JsonObject();
        saveRet.addProperty("phase", "pre_save");
        saveRet.addProperty("saved", saved);
        ctx.recordReturn("MinecraftServer.saveEverything", saveRet);
    }

    private static void runS09ReloadPhase(ServerLevel level, ScenarioContext ctx) {
        BlockEntity raw = level.getBlockEntity(S09_BE_POS);
        JsonObject post = new JsonObject();
        post.addProperty("phase", "post_reload");
        post.addProperty("present", raw instanceof TestBlockEntity);
        if (raw instanceof TestBlockEntity be) {
            post.addProperty("vanillaVal", be.getVanillaVal());
            post.add("forgeData", NbtJson.toJson(be.getPersistentData()));
            post.addProperty("capCounter", be.getCapability(TestCounterCapability.CAPABILITY)
                    .map(TestCounterCapability.ITestCounter::getValue).orElse(-1));
            post.add("fullNbt", NbtJson.toJson(be.saveWithFullMetadata()));
        } else {
            post.add("vanillaVal", JsonNull.INSTANCE);
            post.add("forgeData", JsonNull.INSTANCE);
            post.add("capCounter", JsonNull.INSTANCE);
            post.add("fullNbt", JsonNull.INSTANCE);
        }
        ctx.recordBlockNbt("TestBlockEntity", post);

        // Verify capability deserialization exceptions propagate instead of being silently swallowed.
        TestBlockEntity probe = new TestBlockEntity(S09_BE_POS.above(), TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState());
        CompoundTag corruptTag = new CompoundTag();
        CompoundTag forgeCaps = new CompoundTag();
        CompoundTag capEntry = new CompoundTag();
        capEntry.putBoolean("throw_on_load", true);
        forgeCaps.put(TestMod.BLOCK_ENTITY_CAP_KEY.toString(), capEntry);
        corruptTag.put("ForgeCaps", forgeCaps);

        JsonObject excRec = new JsonObject();
        excRec.addProperty("phase", "post_reload");
        try {
            probe.load(corruptTag);
            excRec.add("thrown", JsonNull.INSTANCE);
        } catch (RuntimeException ex) {
            excRec.addProperty("thrown", ex.getClass().getName() + ":" + ex.getMessage());
        }
        ctx.recordReturn("BlockEntity.loadCorruptCaps", excRec);
    }

    // -------------------------------------------------------------------------
    // S10: net.minecraft.world.level.block.CropBlock#m_213898_ (randomTick)
    // -------------------------------------------------------------------------
    private static void runS10CropRandomTick(ServerLevel level, ScenarioContext ctx) {
        BlockPos cropPos = new BlockPos(1000, 100, 1000);
        BlockPos unloadedPos = new BlockPos(30000, 100, 30000);

        // Setup deterministic hydrated farmland + bright light
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(cropPos.offset(dx, -1, dz),
                        Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7), 3);
                level.setBlock(cropPos.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        level.setBlock(cropPos.offset(0, 2, 0), Blocks.GLOWSTONE.defaultBlockState(), 3);

        final String[] mode = new String[1];
        final Event.Result[] preResult = new Event.Result[]{Event.Result.DEFAULT};
        final Set<BlockPos> watchPositions = Set.of(cropPos, unloadedPos);

        Consumer<BlockEvent.CropGrowEvent.Pre> preListener = event -> {
            if (!watchPositions.contains(event.getPos())) {
                return;
            }
            event.setResult(preResult[0]);
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.add("pos", NbtJson.pos(event.getPos()));
            data.addProperty("state", event.getState().toString());
            data.addProperty("resultSet", event.getResult().name());
            ctx.recordEvent("CropGrowEvent.Pre", data);
        };

        Consumer<BlockEvent.CropGrowEvent.Post> postListener = event -> {
            if (!watchPositions.contains(event.getPos())) {
                return;
            }
            JsonObject data = new JsonObject();
            data.addProperty("case", mode[0]);
            data.add("pos", NbtJson.pos(event.getPos()));
            data.addProperty("originalState", event.getOriginalState().toString());
            data.addProperty("currentState", event.getLevel().getBlockState(event.getPos()).toString());
            ctx.recordEvent("CropGrowEvent.Post", data);
        };

        MinecraftForge.EVENT_BUS.addListener(preListener);
        MinecraftForge.EVENT_BUS.addListener(postListener);
        CropBlock wheat = (CropBlock) Blocks.WHEAT;
        try {
            // Case A: Pre sets ALLOW while RNG returns 1 (vanilla would NOT grow)
            mode[0] = "A_pre_allow_forces_grow";
            preResult[0] = Event.Result.ALLOW;
            BlockState age0 = wheat.getStateForAge(0);
            level.setBlock(cropPos, age0, 3);
            wheat.randomTick(age0, level, cropPos, fixedIntRandom(1));
            recordCropState(level, cropPos, ctx, mode[0]);

            // Case B: Pre sets DENY while RNG returns 0 (vanilla WOULD grow)
            mode[0] = "B_pre_deny_blocks_grow";
            preResult[0] = Event.Result.DENY;
            BlockState age2 = wheat.getStateForAge(2);
            level.setBlock(cropPos, age2, 3);
            wheat.randomTick(age2, level, cropPos, fixedIntRandom(0));
            recordCropState(level, cropPos, ctx, mode[0]);

            // Case C: Pre leaves DEFAULT with RNG returning 0 (normal growth + Post fires)
            mode[0] = "C_pre_default_grows";
            preResult[0] = Event.Result.DEFAULT;
            BlockState age3 = wheat.getStateForAge(3);
            level.setBlock(cropPos, age3, 3);
            wheat.randomTick(age3, level, cropPos, fixedIntRandom(0));
            recordCropState(level, cropPos, ctx, mode[0]);

            // Case D: Unloaded chunk guard (!level.isAreaLoaded(pos, 1) return)
            mode[0] = "D_unloaded_area_guard";
            preResult[0] = Event.Result.ALLOW;
            int cx = unloadedPos.getX() >> 4;
            int cz = unloadedPos.getZ() >> 4;
            boolean loadedBefore = level.hasChunk(cx, cz);
            boolean areaLoadedBefore = level.isAreaLoaded(unloadedPos, 1);
            wheat.randomTick(wheat.getStateForAge(0), level, unloadedPos, fixedIntRandom(0));
            boolean loadedAfter = level.hasChunk(cx, cz);

            JsonObject guard = new JsonObject();
            guard.addProperty("case", mode[0]);
            guard.addProperty("loadedBefore", loadedBefore);
            guard.addProperty("areaLoadedBefore", areaLoadedBefore);
            guard.addProperty("loadedAfter", loadedAfter);
            ctx.recordReturn("CropBlock.unloadedGuard", guard);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(preListener);
            MinecraftForge.EVENT_BUS.unregister(postListener);
            level.setBlock(cropPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(cropPos.offset(0, 2, 0), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordCropState(ServerLevel level, BlockPos pos, ScenarioContext ctx, String cName) {
        JsonObject snap = NbtJson.blockState(pos, level.getBlockState(pos), null);
        snap.addProperty("case", cName);
        ctx.recordBlockNbt("CropBlock", snap);
    }

    private static RandomSource fixedIntRandom(int fixedReturn) {
        return new LegacyRandomSource(12345L) {
            @Override
            public int nextInt(int bound) {
                return bound <= 0 ? 0 : Math.floorMod(fixedReturn, bound);
            }
        };
    }

    // -------------------------------------------------------------------------
    // S11: LootTable (<init>, addPool, freeze, getPool, m_79131_, m_79136_,
    //      removePool) & LootTable$Serializer#serialize (Task 11 Group 1)
    // -------------------------------------------------------------------------
    private static void runS11LootTable(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        // 1. Inspect real server-loaded loot table (catches Forge lootTableId / freeze preservation)
        LootTable dirtTable = server.getLootData().getLootTable(new ResourceLocation("minecraft", "blocks/dirt"));
        JsonObject loaded = new JsonObject();
        loaded.addProperty("lootTableId", String.valueOf(dirtTable.getLootTableId()));
        loaded.addProperty("isFrozen", dirtTable.isFrozen());
        LootPool mainPool = dirtTable.getPool("main");
        loaded.addProperty("hasMainPool", mainPool != null);
        loaded.addProperty("mainPoolName", mainPool == null ? "null" : String.valueOf(mainPool.getName()));
        loaded.addProperty("mainPoolFrozen", mainPool != null && mainPool.isFrozen());
        ctx.recordReturn("LootTable.loadedDirt", loaded);

        // 2. Construct fresh mutable LootTable via Builder -> exercises LootTable#<init> mutable pool storage
        LootPool.Builder poolAlphaBuilder = LootPool.lootPool()
                .name("pool_alpha")
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(Items.COAL));
        LootTable table = LootTable.lootTable().withPool(poolAlphaBuilder).build();
        LootPool poolAlpha = table.getPool("pool_alpha");

        // 3. getPool (existing & missing)
        JsonObject getRes = new JsonObject();
        getRes.addProperty("foundAlpha", poolAlpha != null && "pool_alpha".equals(poolAlpha.getName()));
        getRes.addProperty("missingIsNull", table.getPool("pool_missing") == null);
        ctx.recordReturn("LootTable.getPool", getRes);

        // 4. addPool: valid addition, duplicate-name rejection, duplicate-instance rejection
        LootPool poolBeta = LootPool.lootPool()
                .name("pool_beta")
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(Items.DIAMOND))
                .build();
        table.addPool(poolBeta);

        LootPool dupNamePool = LootPool.lootPool()
                .name("pool_beta")
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(Items.STICK))
                .build();
        String dupNameErr = catchRuntimeName(() -> table.addPool(dupNamePool));
        String dupInstErr = catchRuntimeName(() -> table.addPool(poolBeta));

        LootPool unnamedPool = LootPool.lootPool()
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(Items.FEATHER))
                .build();
        table.addPool(unnamedPool);
        String dupUnnamedInstErr = catchRuntimeName(() -> table.addPool(unnamedPool));

        JsonObject addRes = new JsonObject();
        addRes.addProperty("foundBeta", table.getPool("pool_beta") == poolBeta);
        addRes.addProperty("dupNameErr", dupNameErr);
        addRes.addProperty("dupInstErr", dupInstErr);
        addRes.addProperty("dupUnnamedInstErr", dupUnnamedInstErr);
        addRes.add("rawDropsAfterAdd", rollRawSorted(level, table, 20261226L));
        ctx.recordReturn("LootTable.addPool", addRes);

        // 5. removePool (existing & missing) + verify getRandomItemsRaw reflects removal
        LootPool removedAlpha = table.removePool("pool_alpha");
        LootPool removedMissing = table.removePool("pool_missing");
        JsonObject remRes = new JsonObject();
        remRes.addProperty("removedMatchesAlpha", removedAlpha != null && removedAlpha == poolAlpha);
        remRes.addProperty("alphaGoneAfterRemove", table.getPool("pool_alpha") == null);
        remRes.addProperty("betaStillPresent", table.getPool("pool_beta") == poolBeta);
        remRes.addProperty("removedMissingIsNull", removedMissing == null);
        remRes.add("rawDropsAfterRemove", rollRawSorted(level, table, 20261226L));
        ctx.recordReturn("LootTable.removePool", remRes);

        // 6. validate (m_79136_) on both valid table and table containing an invalid loot-table reference
        ValidationContext validCtx = new ValidationContext(LootContextParamSets.EMPTY, server.getLootData());
        table.validate(validCtx);
        LootPool.Builder brokenPoolBuilder = LootPool.lootPool()
                .name("pool_broken")
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootTableReference.lootTableReference(new ResourceLocation(TestMod.MOD_ID, "nonexistent_loot_ref")));
        LootTable brokenTable = LootTable.lootTable().withPool(brokenPoolBuilder).build();
        ValidationContext brokenCtx = new ValidationContext(LootContextParamSets.EMPTY, server.getLootData());
        brokenTable.validate(brokenCtx);
        JsonObject valRes = new JsonObject();
        valRes.addProperty("validProblemCount", validCtx.getProblems().size());
        valRes.addProperty("brokenProblemCount", brokenCtx.getProblems().size());
        List<String> brokenEntries = new ArrayList<>();
        brokenCtx.getProblems().forEach((k, v) -> brokenEntries.add(k + "=" + v));
        brokenEntries.sort(String::compareTo);
        JsonArray brokenArr = new JsonArray();
        brokenEntries.forEach(brokenArr::add);
        valRes.add("brokenProblems", brokenArr);
        ctx.recordReturn("LootTable.validate", valRes);

        // 7. LootTable$Serializer#serialize (non-empty and empty pool list)
        Gson lootGson = Deserializers.createLootTableSerializer().create();
        JsonElement nonEmptyJson = lootGson.toJsonTree(table);
        JsonElement emptyJson = lootGson.toJsonTree(LootTable.lootTable().build());
        JsonObject serRes = new JsonObject();
        serRes.addProperty("nonEmptyHasPools", nonEmptyJson.isJsonObject() && nonEmptyJson.getAsJsonObject().has("pools"));
        serRes.addProperty("nonEmptyPoolCount",
                nonEmptyJson.isJsonObject() && nonEmptyJson.getAsJsonObject().has("pools")
                        ? nonEmptyJson.getAsJsonObject().getAsJsonArray("pools").size()
                        : -1);
        serRes.addProperty("emptyHasPools", emptyJson.isJsonObject() && emptyJson.getAsJsonObject().has("pools"));
        serRes.addProperty("nonEmptyJson", nonEmptyJson.toString());
        serRes.addProperty("emptyJson", emptyJson.toString());
        ctx.recordReturn("LootTable.Serializer.serialize", serRes);

        // 8. freeze() -> sets table.isFrozen(), freezes every pool, and blocks addPool/removePool
        boolean tableFrozenBefore = table.isFrozen();
        boolean poolFrozenBefore = poolBeta.isFrozen();
        table.freeze();
        LootPool postFreezePool = LootPool.lootPool()
                .name("pool_gamma")
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(Items.IRON_INGOT))
                .build();
        String addAfterFreezeErr = catchRuntimeName(() -> table.addPool(postFreezePool));
        String removeAfterFreezeErr = catchRuntimeName(() -> table.removePool("pool_beta"));

        JsonObject freezeRes = new JsonObject();
        freezeRes.addProperty("tableFrozenBefore", tableFrozenBefore);
        freezeRes.addProperty("poolFrozenBefore", poolFrozenBefore);
        freezeRes.addProperty("tableFrozenAfter", table.isFrozen());
        freezeRes.addProperty("poolFrozenAfter", poolBeta.isFrozen());
        freezeRes.addProperty("addAfterFreezeErr", addAfterFreezeErr);
        freezeRes.addProperty("removeAfterFreezeErr", removeAfterFreezeErr);
        ctx.recordReturn("LootTable.freeze", freezeRes);
    }

    private static JsonArray rollRawSorted(ServerLevel level, LootTable table, long seed) {
        LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
        LootContext lootCtx = new LootContext.Builder(params).withOptionalRandomSeed(seed).create(null);
        List<ItemStack> drops = new ArrayList<>();
        table.getRandomItemsRaw(lootCtx, drops::add);
        List<String> names = new ArrayList<>(drops.size());
        for (ItemStack st : drops) {
            names.add(BuiltInRegistries.ITEM.getKey(st.getItem()) + "*" + st.getCount());
        }
        names.sort(String::compareTo);
        JsonArray arr = new JsonArray();
        names.forEach(arr::add);
        return arr;
    }

    private static String catchRuntimeName(Runnable action) {
        try {
            action.run();
            return "NONE";
        } catch (RuntimeException ex) {
            return ex.getClass().getSimpleName() + ":" + ex.getMessage();
        }
    }

    // -------------------------------------------------------------------------
    // S12b: RegistryCodecs#m_246213_ (fullCodec) (Task 11 Group 2)
    // -------------------------------------------------------------------------
    private static void runS12bRegistryCodecs(ScenarioContext ctx) {
        // LenientUnboundedMapCodec (Forge MC-197860 fix) keeps valid entries that appear
        // AFTER an invalid entry in resultOrPartial(), whereas vanilla UnboundedMapCodec stops
        // adding subsequent entries once r becomes an error.
        ResourceKey<Registry<Integer>> testRegKey =
                ResourceKey.createRegistryKey(new ResourceLocation(TestMod.MOD_ID, "s12_test_reg"));
        Codec<Registry<Integer>> fullCodec = RegistryCodecs.fullCodec(testRegKey, Lifecycle.stable(), Codec.INT);

        JsonObject mixedJson = new JsonObject();
        mixedJson.addProperty(TestMod.MOD_ID + ":good_a", 10);
        mixedJson.addProperty(TestMod.MOD_ID + ":bad_entry", "not_an_integer");
        mixedJson.addProperty(TestMod.MOD_ID + ":good_b", 25);

        DataResult<Registry<Integer>> mixedRes = fullCodec.parse(JsonOps.INSTANCE, mixedJson);
        Registry<Integer> partialReg = mixedRes.resultOrPartial(msg -> {}).orElse(null);
        JsonObject codecOut = new JsonObject();
        codecOut.addProperty("mixedIsSuccess", mixedRes.result().isPresent());
        codecOut.addProperty("mixedHasError", mixedRes.error().isPresent());
        codecOut.addProperty("mixedPartialPresent", partialReg != null);
        JsonArray partialKeys = new JsonArray();
        if (partialReg != null) {
            List<String> ks = new ArrayList<>();
            for (ResourceLocation k : partialReg.keySet()) {
                ks.add(k.toString());
            }
            ks.sort(String::compareTo);
            ks.forEach(partialKeys::add);
            Integer aVal = partialReg.get(new ResourceLocation(TestMod.MOD_ID, "good_a"));
            Integer bVal = partialReg.get(new ResourceLocation(TestMod.MOD_ID, "good_b"));
            codecOut.addProperty("goodA", aVal == null ? -1 : aVal);
            codecOut.addProperty("goodB", bVal == null ? -1 : bVal);
        } else {
            codecOut.addProperty("goodA", -1);
            codecOut.addProperty("goodB", -1);
        }
        codecOut.add("partialKeys", partialKeys);
        ctx.recordReturn("RegistryCodecs.fullCodec.mixed", codecOut);

        JsonObject validJson = new JsonObject();
        validJson.addProperty(TestMod.MOD_ID + ":only_good", 77);
        DataResult<Registry<Integer>> validRes = fullCodec.parse(JsonOps.INSTANCE, validJson);
        Registry<Integer> validReg = validRes.result().orElse(null);
        boolean roundTripOk = false;
        if (validReg != null) {
            DataResult<JsonElement> encoded = fullCodec.encodeStart(JsonOps.INSTANCE, validReg);
            roundTripOk = encoded.result().isPresent()
                    && encoded.result().get().isJsonObject()
                    && encoded.result().get().getAsJsonObject().get(TestMod.MOD_ID + ":only_good").getAsInt() == 77;
        }
        JsonObject validOut = new JsonObject();
        validOut.addProperty("validRoundTripOk", roundTripOk);
        ctx.recordReturn("RegistryCodecs.fullCodec.validRoundTrip", validOut);
    }

    // -------------------------------------------------------------------------
    // S12: TagFile#remove & TagLoader#m_144495_ (load) (Task 11 Group 2)
    // -------------------------------------------------------------------------
    private static void runS12Tags(ScenarioContext ctx) {
        // 1. TagFile#remove() (JSON decode with/without "remove", 3-arg ctor, 2-arg ctor, encode)
        JsonObject tfJson = new JsonObject();
        JsonArray tfValues = new JsonArray();
        tfValues.add("minecraft:stone");
        tfValues.add("minecraft:dirt");
        tfJson.add("values", tfValues);
        tfJson.addProperty("replace", false);
        JsonArray tfRemove = new JsonArray();
        tfRemove.add("minecraft:dirt");
        tfJson.add("remove", tfRemove);

        TagFile parsedWithRemove = TagFile.CODEC.parse(JsonOps.INSTANCE, tfJson)
                .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });

        JsonObject tfNoRemJson = new JsonObject();
        JsonArray tfNoRemVals = new JsonArray();
        tfNoRemVals.add("minecraft:stone");
        tfNoRemJson.add("values", tfNoRemVals);
        TagFile parsedNoRemove = TagFile.CODEC.parse(JsonOps.INSTANCE, tfNoRemJson)
                .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });

        TagEntry stoneEntry = TagEntry.element(new ResourceLocation("minecraft", "stone"));
        TagEntry dirtEntry = TagEntry.element(new ResourceLocation("minecraft", "dirt"));
        TagFile ctor3 = new TagFile(List.of(stoneEntry, dirtEntry), false, List.of(dirtEntry));
        TagFile ctor2 = new TagFile(List.of(stoneEntry), true);

        JsonElement encodedCtor3 = TagFile.CODEC.encodeStart(JsonOps.INSTANCE, ctor3)
                .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });

        JsonObject tfOut = new JsonObject();
        tfOut.add("parsedValues", tagEntryStrings(parsedWithRemove.entries()));
        tfOut.addProperty("parsedReplace", parsedWithRemove.replace());
        tfOut.add("parsedRemove", tagEntryStrings(parsedWithRemove.remove()));
        tfOut.addProperty("parsedNoRemoveCount", parsedNoRemove.remove().size());
        tfOut.add("ctor3Remove", tagEntryStrings(ctor3.remove()));
        tfOut.addProperty("ctor2RemoveCount", ctor2.remove().size());
        tfOut.addProperty("ctor3EncodedHasRemove",
                encodedCtor3.isJsonObject() && encodedCtor3.getAsJsonObject().has("remove")
                        && encodedCtor3.getAsJsonObject().getAsJsonArray("remove").size() == 1);
        ctx.recordReturn("TagFile.remove", tfOut);

        // 3. TagLoader#m_144495_ (load) + build with stacked in-memory packs and programmatic EntryWithSource
        String dir = "tags/s12_items";
        ResourceLocation samplePath = new ResourceLocation(TestMod.MOD_ID, dir + "/sample.json");
        ResourceLocation readdPath = new ResourceLocation(TestMod.MOD_ID, dir + "/readd.json");

        InMemoryTagPack packA = new InMemoryTagPack("s12_pack_a", Map.of(
                samplePath, "{\"values\":[\"minecraft:stone\",\"minecraft:dirt\",\"minecraft:oak_planks\"]}",
                readdPath, "{\"values\":[\"minecraft:coal\"]}"
        ));
        InMemoryTagPack packB = new InMemoryTagPack("s12_pack_b", Map.of(
                samplePath, "{\"values\":[\"minecraft:gold_ingot\"],\"remove\":[\"minecraft:dirt\",\"minecraft:nonexistent_item\"]}",
                readdPath, "{\"values\":[],\"remove\":[\"minecraft:coal\"]}"
        ));
        InMemoryTagPack packC = new InMemoryTagPack("s12_pack_c", Map.of(
                samplePath, "{\"values\":[\"minecraft:sand\"],\"remove\":[\"minecraft:oak_planks\"]}",
                readdPath, "{\"values\":[\"minecraft:coal\"]}"
        ));

        TagLoader<String> loader = new TagLoader<>(
                id -> id.getPath().contains("nonexistent") ? Optional.empty() : Optional.of(id.toString()),
                dir
        );
        Map<ResourceLocation, List<TagLoader.EntryWithSource>> loaded;
        Map<ResourceLocation, Collection<String>> built;
        try (CloseableResourceManager rm = new MultiPackResourceManager(PackType.SERVER_DATA, List.<PackResources>of(packA, packB, packC))) {
            loaded = loader.load(rm);
            built = loader.build(loaded);
        }

        JsonObject loadedObj = new JsonObject();
        List<ResourceLocation> loadedIds = new ArrayList<>(loaded.keySet());
        loadedIds.sort(Comparator.comparing(ResourceLocation::toString));
        for (ResourceLocation id : loadedIds) {
            JsonArray arr = new JsonArray();
            for (TagLoader.EntryWithSource ews : loaded.get(id)) {
                arr.add(ews.entry().toString() + "@" + ews.source() + "#rem=" + ews.remove());
            }
            loadedObj.add(id.toString(), arr);
        }

        JsonObject builtObj = new JsonObject();
        List<ResourceLocation> builtIds = new ArrayList<>(built.keySet());
        builtIds.sort(Comparator.comparing(ResourceLocation::toString));
        for (ResourceLocation id : builtIds) {
            JsonArray arr = new JsonArray();
            for (String v : built.get(id)) {
                arr.add(v);
            }
            builtObj.add(id.toString(), arr);
        }

        // Programmatic TagLoader.build using Forge 3-arg EntryWithSource(entry, source, remove=true)
        ResourceLocation manualId = new ResourceLocation(TestMod.MOD_ID, "manual_remove");
        TagEntry missingEntry = TagEntry.element(new ResourceLocation("minecraft", "nonexistent_manual"));
        Map<ResourceLocation, List<TagLoader.EntryWithSource>> manualInput = new LinkedHashMap<>();
        manualInput.put(manualId, List.of(
                new TagLoader.EntryWithSource(stoneEntry, "m1"),
                new TagLoader.EntryWithSource(dirtEntry, "m1"),
                new TagLoader.EntryWithSource(dirtEntry, "m2", true),
                new TagLoader.EntryWithSource(missingEntry, "m2", true)
        ));
        Map<ResourceLocation, Collection<String>> manualBuilt = loader.build(manualInput);
        JsonArray manualArr = new JsonArray();
        Collection<String> manualVals = manualBuilt.get(manualId);
        if (manualVals != null) {
            for (String v : manualVals) {
                manualArr.add(v);
            }
        }

        JsonObject loaderOut = new JsonObject();
        loaderOut.add("loaded", loadedObj);
        loaderOut.add("built", builtObj);
        loaderOut.add("manualBuilt", manualArr);
        ctx.recordReturn("TagLoader.loadAndBuild", loaderOut);
    }

    private static JsonArray tagEntryStrings(List<TagEntry> entries) {
        JsonArray arr = new JsonArray();
        for (TagEntry e : entries) {
            arr.add(e.toString());
        }
        return arr;
    }

    private static final class InMemoryTagPack extends AbstractPackResources {
        private final Map<ResourceLocation, byte[]> files;
        private final Set<String> namespaces;

        InMemoryTagPack(String id, Map<ResourceLocation, String> jsonFiles) {
            super(id, true);
            this.files = new LinkedHashMap<>();
            TreeSet<String> ns = new TreeSet<>();
            for (Map.Entry<ResourceLocation, String> e : jsonFiles.entrySet()) {
                this.files.put(e.getKey(), e.getValue().getBytes(StandardCharsets.UTF_8));
                ns.add(e.getKey().getNamespace());
            }
            this.namespaces = Set.copyOf(ns);
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType packType, ResourceLocation location) {
            if (packType != PackType.SERVER_DATA) {
                return null;
            }
            byte[] data = files.get(location);
            return data == null ? null : () -> new ByteArrayInputStream(data);
        }

        @Override
        public void listResources(PackType packType, String namespace, String path, ResourceOutput resourceOutput) {
            if (packType != PackType.SERVER_DATA) {
                return;
            }
            String prefix = path.isEmpty() ? "" : path + "/";
            for (Map.Entry<ResourceLocation, byte[]> e : files.entrySet()) {
                ResourceLocation loc = e.getKey();
                if (loc.getNamespace().equals(namespace) && loc.getPath().startsWith(prefix)) {
                    byte[] data = e.getValue();
                    resourceOutput.accept(loc, () -> new ByteArrayInputStream(data));
                }
            }
        }

        @Override
        public Set<String> getNamespaces(PackType packType) {
            return packType == PackType.SERVER_DATA ? namespaces : Set.of();
        }

        @Override
        public void close() {
        }
    }

    // -------------------------------------------------------------------------
    // S13: AbstractFurnaceBlockEntity (m_7743_, m_58399_, m_155013_),
    //      BrewingStandBlockEntity (m_155290_), HopperBlockEntity (m_155552_)
    //      (Task 11 Group 3)
    // -------------------------------------------------------------------------
    private static void runS13FurnaceBrewingHopper(ServerLevel level, ScenarioContext ctx) {
        BlockPos furnacePos = new BlockPos(1100, 100, 1100);
        BlockPos blastPos = new BlockPos(1102, 100, 1100);
        BlockPos brewPos = new BlockPos(1104, 100, 1100);
        BlockPos hopperPos = new BlockPos(1106, 100, 1100);
        BlockPos handlerPos = hopperPos.above();

        final boolean[] watchingFuel = new boolean[1];
        final boolean[] zeroCoal = new boolean[1];
        final String[] fuelPhase = new String[1];
        final boolean[] watchingBrew = new boolean[1];
        final boolean[] cancelBrew = new boolean[1];
        final String[] brewPhase = new String[1];

        Consumer<FurnaceFuelBurnTimeEvent> fuelListener = event -> {
            if (!watchingFuel[0]) {
                return;
            }
            ItemStack st = event.getItemStack();
            if (st.is(Items.FEATHER)) {
                event.setBurnTime(250);
            } else if (zeroCoal[0] && st.is(Items.COAL)) {
                event.setBurnTime(0);
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("phase", fuelPhase[0]);
            ev.addProperty("item", BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
            ev.addProperty("recipeType", event.getRecipeType() == null ? "null" : String.valueOf(event.getRecipeType()));
            ev.addProperty("burnTime", event.getBurnTime());
            ctx.recordEvent("FurnaceFuelBurnTimeEvent", ev);
        };

        Consumer<PotionBrewEvent.Pre> brewPreListener = event -> {
            if (!watchingBrew[0]) {
                return;
            }
            if (cancelBrew[0]) {
                event.setCanceled(true);
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("phase", brewPhase[0]);
            ev.addProperty("canceled", event.isCanceled());
            ev.add("slot0", NbtJson.itemStack(event.getItem(0)));
            ev.add("slot3", NbtJson.itemStack(event.getItem(3)));
            ctx.recordEvent("PotionBrewEvent.Pre", ev);
        };

        Consumer<PotionBrewEvent.Post> brewPostListener = event -> {
            if (!watchingBrew[0]) {
                return;
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("phase", brewPhase[0]);
            ev.add("slot0", NbtJson.itemStack(event.getItem(0)));
            ev.add("slot3", NbtJson.itemStack(event.getItem(3)));
            ctx.recordEvent("PotionBrewEvent.Post", ev);
        };

        MinecraftForge.EVENT_BUS.addListener(fuelListener);
        MinecraftForge.EVENT_BUS.addListener(brewPreListener);
        MinecraftForge.EVENT_BUS.addListener(brewPostListener);
        try {
            // 1. AbstractFurnaceBlockEntity#isFuel (m_58399_) & getBurnDuration (m_7743_)
            watchingFuel[0] = true;
            fuelPhase[0] = "isFuel";
            boolean customIsFuel = AbstractFurnaceBlockEntity.isFuel(new ItemStack(TestMod.TEST_FUEL_REMAINDER_ITEM.get()));
            boolean featherIsFuel = AbstractFurnaceBlockEntity.isFuel(new ItemStack(Items.FEATHER));
            zeroCoal[0] = true;
            boolean coalZeroedIsFuel = AbstractFurnaceBlockEntity.isFuel(new ItemStack(Items.COAL));
            zeroCoal[0] = false;
            boolean coalNormalIsFuel = AbstractFurnaceBlockEntity.isFuel(new ItemStack(Items.COAL));

            // Smelting vs Blasting burn time on TestFuelRemainderItem + event-overridden Feather
            fuelPhase[0] = "furnace_smelting";
            level.setBlock(furnacePos, Blocks.FURNACE.defaultBlockState(), 3);
            FurnaceBlockEntity furnace = (FurnaceBlockEntity) level.getBlockEntity(furnacePos);
            furnace.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            furnace.setItem(1, taggedFuelRemainder(1, "f1"));
            AbstractFurnaceBlockEntity.serverTick(level, furnacePos, level.getBlockState(furnacePos), furnace);
            int smeltingBurn = furnace.saveWithoutMetadata().getInt("BurnTime");
            ItemStack furnaceSlot1Count1 = furnace.getItem(1).copy();

            fuelPhase[0] = "blast_furnace";
            level.setBlock(blastPos, Blocks.BLAST_FURNACE.defaultBlockState(), 3);
            BlastFurnaceBlockEntity blast = (BlastFurnaceBlockEntity) level.getBlockEntity(blastPos);
            blast.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            blast.setItem(1, taggedFuelRemainder(1, "b_blast"));
            AbstractFurnaceBlockEntity.serverTick(level, blastPos, level.getBlockState(blastPos), blast);
            int blastingBurn = blast.saveWithoutMetadata().getInt("BurnTime");
            ItemStack blastSlot1 = blast.getItem(1).copy();

            fuelPhase[0] = "furnace_feather_event";
            level.setBlock(furnacePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(furnacePos, Blocks.FURNACE.defaultBlockState(), 3);
            furnace = (FurnaceBlockEntity) level.getBlockEntity(furnacePos);
            furnace.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            furnace.setItem(1, new ItemStack(Items.FEATHER, 1));
            AbstractFurnaceBlockEntity.serverTick(level, furnacePos, level.getBlockState(furnacePos), furnace);
            int featherBurn = furnace.saveWithoutMetadata().getInt("BurnTime");
            watchingFuel[0] = false;

            JsonObject fuelOut = new JsonObject();
            fuelOut.addProperty("customIsFuel", customIsFuel);
            fuelOut.addProperty("featherIsFuel", featherIsFuel);
            fuelOut.addProperty("coalZeroedIsFuel", coalZeroedIsFuel);
            fuelOut.addProperty("coalNormalIsFuel", coalNormalIsFuel);
            fuelOut.addProperty("smeltingBurn", smeltingBurn);
            fuelOut.addProperty("blastingBurn", blastingBurn);
            fuelOut.addProperty("featherBurn", featherBurn);
            ctx.recordReturn("Furnace.isFuelAndBurnDuration", fuelOut);

            // 2. AbstractFurnaceBlockEntity#serverTick (m_155013_) crafting remainder (count=1 & count=2)
            level.setBlock(furnacePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(furnacePos, Blocks.FURNACE.defaultBlockState(), 3);
            furnace = (FurnaceBlockEntity) level.getBlockEntity(furnacePos);
            furnace.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            furnace.setItem(1, taggedFuelRemainder(2, "f2"));
            AbstractFurnaceBlockEntity.serverTick(level, furnacePos, level.getBlockState(furnacePos), furnace);
            ItemStack furnaceSlot1Count2 = furnace.getItem(1).copy();

            JsonObject remOut = new JsonObject();
            remOut.add("slot1AfterCount1", NbtJson.itemStack(furnaceSlot1Count1));
            remOut.add("blastSlot1AfterCount1", NbtJson.itemStack(blastSlot1));
            remOut.add("slot1AfterCount2", NbtJson.itemStack(furnaceSlot1Count2));
            ctx.recordReturn("Furnace.serverTickRemainder", remOut);

            // 3. BrewingStandBlockEntity#doBrew (m_155290_): Pre cancel, custom recipe + Post + count=1/2 remainders
            if (!level.isPositionEntityTicking(brewPos)) {
                throw new IllegalStateException("s13 brewPos chunk is not ENTITY_TICKING: " + brewPos);
            }
            AABB brewBox = new AABB(brewPos).inflate(2.0);
            clearRegionEntities(level, brewBox);
            level.setBlock(brewPos, Blocks.BREWING_STAND.defaultBlockState(), 3);
            BrewingStandBlockEntity stand = (BrewingStandBlockEntity) level.getBlockEntity(brewPos);

            watchingBrew[0] = true;
            // Case A: PotionBrewEvent.Pre cancels
            brewPhase[0] = "A_pre_cancel";
            cancelBrew[0] = true;
            prepareBrewStand(stand, new ItemStack(Items.GLASS_BOTTLE), taggedFuelRemainder(1, "brew_cancel"));
            BrewingStandBlockEntity.serverTick(level, brewPos, level.getBlockState(brewPos), stand);
            JsonObject brewA = new JsonObject();
            brewA.add("slot0", NbtJson.itemStack(stand.getItem(0)));
            brewA.add("slot3", NbtJson.itemStack(stand.getItem(3)));

            // Case B: Custom BrewingRecipeRegistry + Post + count=1 remainder in slot 3
            brewPhase[0] = "B_brew_count1";
            cancelBrew[0] = false;
            prepareBrewStand(stand, new ItemStack(Items.GLASS_BOTTLE), taggedFuelRemainder(1, "brew_c1"));
            BrewingStandBlockEntity.serverTick(level, brewPos, level.getBlockState(brewPos), stand);
            JsonObject brewB = new JsonObject();
            brewB.add("slot0", NbtJson.itemStack(stand.getItem(0)));
            brewB.add("slot3", NbtJson.itemStack(stand.getItem(3)));

            // Case C: count=2 ingredient -> drops remainder ItemEntity into world
            brewPhase[0] = "C_brew_count2_drop";
            clearRegionEntities(level, brewBox);
            prepareBrewStand(stand, new ItemStack(Items.GLASS_BOTTLE), taggedFuelRemainder(2, "brew_c2"));
            BrewingStandBlockEntity.serverTick(level, brewPos, level.getBlockState(brewPos), stand);
            JsonArray brewDrops = new JsonArray();
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, brewBox);
            dropped.sort(Comparator.comparing(e -> BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString()));
            for (ItemEntity ie : dropped) {
                brewDrops.add(NbtJson.itemStack(ie.getItem()));
            }
            JsonObject brewC = new JsonObject();
            brewC.add("slot0", NbtJson.itemStack(stand.getItem(0)));
            brewC.add("slot3", NbtJson.itemStack(stand.getItem(3)));
            brewC.add("dropped", brewDrops);
            watchingBrew[0] = false;

            JsonObject brewOut = new JsonObject();
            brewOut.add("caseA", brewA);
            brewOut.add("caseB", brewB);
            brewOut.add("caseC", brewC);
            ctx.recordReturn("BrewingStand.doBrew", brewOut);

            // 4. HopperBlockEntity#suckInItems (m_155552_): Forge IItemHandler extractHook + short-circuit
            AABB hopperBox = new AABB(handlerPos).inflate(1.5);
            clearRegionEntities(level, hopperBox);
            level.setBlock(hopperPos, Blocks.HOPPER.defaultBlockState(), 3);
            level.setBlock(handlerPos, TestMod.TEST_ITEM_HANDLER_BLOCK.get().defaultBlockState(), 3);
            HopperBlockEntity hopper = (HopperBlockEntity) level.getBlockEntity(hopperPos);
            TestItemHandlerBlockEntity handlerBe = (TestItemHandlerBlockEntity) level.getBlockEntity(handlerPos);
            handlerBe.getHandler().setStackInSlot(0, new ItemStack(Items.EMERALD, 3));

            boolean suckedFromCap = HopperBlockEntity.suckInItems(level, hopper);
            ItemStack hopperAfterCap = hopper.getItem(0).copy();
            ItemStack handlerAfterCap = handlerBe.getHandler().getStackInSlot(0).copy();

            // Clear both and spawn loose ItemEntity inside handlerPos; extractHook must return false (short-circuit)
            hopper.setItem(0, ItemStack.EMPTY);
            handlerBe.getHandler().setStackInSlot(0, ItemStack.EMPTY);
            ItemEntity loose = new ItemEntity(level,
                    handlerPos.getX() + 0.5, handlerPos.getY() + 0.25, handlerPos.getZ() + 0.5,
                    new ItemStack(Items.GOLD_NUGGET, 1));
            loose.setNoGravity(true);
            loose.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(loose);
            boolean suckedEmptyCap = HopperBlockEntity.suckInItems(level, hopper);
            ItemStack hopperAfterEmptyCap = hopper.getItem(0).copy();
            boolean looseStillAlive = !loose.isRemoved();
            loose.discard();

            JsonObject hopperOut = new JsonObject();
            hopperOut.addProperty("suckedFromCap", suckedFromCap);
            hopperOut.add("hopperAfterCap", NbtJson.itemStack(hopperAfterCap));
            hopperOut.add("handlerAfterCap", NbtJson.itemStack(handlerAfterCap));
            hopperOut.addProperty("suckedEmptyCap", suckedEmptyCap);
            hopperOut.add("hopperAfterEmptyCap", NbtJson.itemStack(hopperAfterEmptyCap));
            hopperOut.addProperty("looseStillAlive", looseStillAlive);
            ctx.recordReturn("Hopper.suckInItems", hopperOut);
        } finally {
            watchingFuel[0] = false;
            watchingBrew[0] = false;
            MinecraftForge.EVENT_BUS.unregister(fuelListener);
            MinecraftForge.EVENT_BUS.unregister(brewPreListener);
            MinecraftForge.EVENT_BUS.unregister(brewPostListener);
            clearRegionEntities(level, new AABB(brewPos).inflate(2.0));
            clearRegionEntities(level, new AABB(handlerPos).inflate(1.5));
            level.setBlock(furnacePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(blastPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(brewPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(handlerPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(hopperPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static ItemStack taggedFuelRemainder(int count, String remTag) {
        ItemStack stack = new ItemStack(TestMod.TEST_FUEL_REMAINDER_ITEM.get(), count);
        CompoundTag tag = new CompoundTag();
        tag.putString("rem_tag", remTag);
        stack.setTag(tag);
        return stack;
    }

    private static void prepareBrewStand(BrewingStandBlockEntity stand, ItemStack bottle, ItemStack ingredient) {
        CompoundTag tag = new CompoundTag();
        tag.putShort("BrewTime", (short) 1);
        tag.putByte("Fuel", (byte) 20);
        stand.load(tag);
        stand.setItem(0, bottle);
        stand.setItem(1, ItemStack.EMPTY);
        stand.setItem(2, ItemStack.EMPTY);
        stand.setItem(3, ingredient);
    }

    // -------------------------------------------------------------------------
    // S14: Group 4 entity sleep & dimension conflicts:
    //   ServerPlayer#m_7720_, Player#m_8119_, LivingEntity#m_21259_, LivingEntity#m_5802_, Entity#m_5489_
    // -------------------------------------------------------------------------
    private static void runS14EntitiesSleepDimension(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        BlockPos bedHeadPos = new BlockPos(1200, 100, 1200);
        BlockPos bedFootPos = bedHeadPos.south();
        BlockPos customBedPos = new BlockPos(1203, 100, 1200);
        BlockPos stoneBedPos = new BlockPos(1205, 100, 1200);
        BlockPos pigPos = new BlockPos(1207, 100, 1200);

        ServerPlayer sleepPlayer = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000014"), "VerifierPlayer14"));
        RecordingPacketListener.attach(server, sleepPlayer, ctx, false);
        sleepPlayer.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);

        Player tickPlayer = new Player(level, bedHeadPos, 0.0F,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000114"), "VerifierTickPlayer14")) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
        tickPlayer.setNoGravity(true);

        final boolean[] watchingSleepInBed = new boolean[]{false};
        final boolean[] cancelSleepInBed = new boolean[]{false};
        final boolean[] watchingSleepTime = new boolean[]{false};
        final Event.Result[] sleepTimeResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] watchingPlayerTick = new boolean[]{false};
        final boolean[] watchingTravel = new boolean[]{false};
        final boolean[] cancelTravel = new boolean[]{false};
        final UUID[] activeTravelUuid = new UUID[1];

        Consumer<PlayerSleepInBedEvent> sleepInBedListener = event -> {
            if (!watchingSleepInBed[0] || event.getEntity() != sleepPlayer) {
                return;
            }
            if (cancelSleepInBed[0]) {
                event.setResult(Player.BedSleepingProblem.OTHER_PROBLEM);
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("cancel", cancelSleepInBed[0]);
            ev.addProperty("result", event.getResultStatus() == null ? "null" : event.getResultStatus().name());
            ctx.recordEvent("PlayerSleepInBedEvent", ev);
        };

        Consumer<SleepingTimeCheckEvent> sleepTimeListener = event -> {
            if (!watchingSleepTime[0]) {
                return;
            }
            if (event.getEntity() != sleepPlayer && event.getEntity() != tickPlayer) {
                return;
            }
            event.setResult(sleepTimeResult[0]);
            JsonObject ev = new JsonObject();
            ev.addProperty("player", event.getEntity().getGameProfile().getName());
            ev.addProperty("result", sleepTimeResult[0].name());
            ev.addProperty("hasPos", event.getSleepingLocation().isPresent());
            ctx.recordEvent("SleepingTimeCheckEvent", ev);
        };

        Consumer<TickEvent.PlayerTickEvent> playerTickListener = event -> {
            if (!watchingPlayerTick[0] || event.player != tickPlayer) {
                return;
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("phase", event.phase.name());
            ev.addProperty("sleeping", event.player.isSleeping());
            ctx.recordEvent("TickEvent.PlayerTickEvent", ev);
        };

        Consumer<EntityTravelToDimensionEvent> travelListener = event -> {
            if (!watchingTravel[0] || activeTravelUuid[0] == null || !activeTravelUuid[0].equals(event.getEntity().getUUID())) {
                return;
            }
            if (cancelTravel[0]) {
                event.setCanceled(true);
            }
            JsonObject ev = new JsonObject();
            ev.addProperty("dimension", event.getDimension().location().toString());
            ev.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("EntityTravelToDimensionEvent", ev);
        };

        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> ctx.recordEvent(hookName, NbtJson.fromMap(fields)));
        MinecraftForge.EVENT_BUS.addListener(sleepInBedListener);
        MinecraftForge.EVENT_BUS.addListener(sleepTimeListener);
        MinecraftForge.EVENT_BUS.addListener(playerTickListener);
        MinecraftForge.EVENT_BUS.addListener(travelListener);

        long savedDayTime = level.getDayTime();
        List<Entity> toCleanup = new ArrayList<>();
        ServerLevel endLevel = server.getLevel(Level.END);
        try {
            // Prepare arena floor & clear air
            for (int x = 1198; x <= 1210; x++) {
                for (int z = 1198; z <= 1204; z++) {
                    level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                    for (int y = 100; y <= 103; y++) {
                        level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
            for (Entity m : level.getEntities((Entity) null, new AABB(bedHeadPos).inflate(16.0), e -> e instanceof Monster)) {
                m.discard();
            }

            // Place vanilla RED_BED (HEAD at bedHeadPos facing NORTH, FOOT at bedHeadPos.south())
            level.setBlock(bedFootPos, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.FOOT)
                    .setValue(BedBlock.OCCUPIED, false), 3);
            level.setBlock(bedHeadPos, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.HEAD)
                    .setValue(BedBlock.OCCUPIED, false), 3);

            // 1. ServerPlayer#startSleepInBed (m_7720_): P57a (onPlayerSleepInBed) & P57b (fireSleepingTimeCheck)
            sleepPlayer.setPos(bedHeadPos.getX() + 0.5, bedHeadPos.getY() + 0.5, bedHeadPos.getZ() + 0.5);
            watchingSleepInBed[0] = true;
            watchingSleepTime[0] = true;

            // Case A: night + PlayerSleepInBedEvent cancels -> OTHER_PROBLEM
            level.setDayTime(18000L);
            cancelSleepInBed[0] = true;
            sleepTimeResult[0] = Event.Result.DEFAULT;
            Either<Player.BedSleepingProblem, Unit> resCancel = sleepPlayer.startSleepInBed(bedHeadPos);

            // Case B: day + SleepingTimeCheckEvent ALLOW -> succeeds
            level.setDayTime(6000L);
            cancelSleepInBed[0] = false;
            sleepTimeResult[0] = Event.Result.ALLOW;
            Either<Player.BedSleepingProblem, Unit> resDayAllow = sleepPlayer.startSleepInBed(bedHeadPos);
            boolean sleptInDay = sleepPlayer.isSleeping();
            if (sleptInDay) {
                sleepPlayer.stopSleepInBed(true, false);
            }

            // Case C: night + SleepingTimeCheckEvent DENY -> NOT_POSSIBLE_NOW
            level.setDayTime(18000L);
            sleepTimeResult[0] = Event.Result.DENY;
            Either<Player.BedSleepingProblem, Unit> resNightDeny = sleepPlayer.startSleepInBed(bedHeadPos);

            watchingSleepInBed[0] = false;
            JsonObject spSleepOut = new JsonObject();
            spSleepOut.addProperty("nightCancel", formatSleepEither(resCancel));
            spSleepOut.addProperty("dayAllow", formatSleepEither(resDayAllow));
            spSleepOut.addProperty("sleptInDay", sleptInDay);
            spSleepOut.addProperty("nightDeny", formatSleepEither(resNightDeny));
            ctx.recordReturn("ServerPlayer.startSleepInBed", spSleepOut);

            // 2. Player#tick (m_8119_): P58a (PreTick), P58b (fireSleepingTimeCheck), P58c (PostTick)
            level.setDayTime(6000L);
            tickPlayer.setPos(bedHeadPos.getX() + 0.5, bedHeadPos.getY() + 0.5, bedHeadPos.getZ() + 0.5);
            tickPlayer.startSleeping(bedHeadPos);
            watchingPlayerTick[0] = true;

            sleepTimeResult[0] = Event.Result.ALLOW;
            tickPlayer.tick();
            boolean stillSleepingDayAllow = tickPlayer.isSleeping();

            sleepTimeResult[0] = Event.Result.DEFAULT;
            tickPlayer.tick();
            boolean stillSleepingDayDefault = tickPlayer.isSleeping();

            watchingPlayerTick[0] = false;
            watchingSleepTime[0] = false;
            JsonObject pTickOut = new JsonObject();
            pTickOut.addProperty("stillSleepingDayAllow", stillSleepingDayAllow);
            pTickOut.addProperty("stillSleepingDayDefault", stillSleepingDayDefault);
            ctx.recordReturn("Player.tick", pTickOut);

            // 3. LivingEntity#getBedOrientation (m_21259_) & startSleeping (m_5802_): P59a, P59b, P60a, P60b
            level.setBlock(customBedPos, TestMod.TEST_BED_BLOCK.get().defaultBlockState()
                    .setValue(TestBedBlock.FACING, Direction.WEST)
                    .setValue(TestBedBlock.OCCUPIED, false), 3);
            level.setBlock(stoneBedPos, Blocks.STONE.defaultBlockState(), 3);

            Pig bedPig = EntityType.PIG.create(level);
            bedPig.setPos(customBedPos.getX() + 0.5, customBedPos.getY() + 0.5, customBedPos.getZ() + 0.5);
            bedPig.setNoAi(true);
            bedPig.setNoGravity(true);
            level.addFreshEntity(bedPig);
            toCleanup.add(bedPig);

            Direction dirNotSleeping = bedPig.getBedOrientation();

            bedPig.startSleeping(customBedPos);
            boolean customBedOccupied = level.getBlockState(customBedPos).getValue(TestBedBlock.OCCUPIED);
            Direction dirCustomBed = bedPig.getBedOrientation();
            bedPig.stopSleeping();

            bedPig.startSleeping(stoneBedPos);
            Direction dirStoneBlock = bedPig.getBedOrientation();
            bedPig.stopSleeping();

            JsonObject livingSleepOut = new JsonObject();
            livingSleepOut.addProperty("dirNotSleeping", dirNotSleeping == null ? "null" : dirNotSleeping.getName());
            livingSleepOut.addProperty("customBedOccupied", customBedOccupied);
            livingSleepOut.addProperty("dirCustomBed", dirCustomBed == null ? "null" : dirCustomBed.getName());
            livingSleepOut.addProperty("dirStoneBlock", dirStoneBlock == null ? "null" : dirStoneBlock.getName());
            ctx.recordReturn("LivingEntity.sleepHooks", livingSleepOut);

            // 4. Entity#changeDimension (m_5489_): P61 (delegation to Forge changeDimension -> EntityTravelToDimensionEvent)
            Pig travelPig = EntityType.PIG.create(level);
            travelPig.setPos(pigPos.getX() + 0.5, pigPos.getY() + 0.5, pigPos.getZ() + 0.5);
            travelPig.setNoAi(true);
            travelPig.setNoGravity(true);
            level.addFreshEntity(travelPig);
            toCleanup.add(travelPig);

            activeTravelUuid[0] = travelPig.getUUID();
            watchingTravel[0] = true;
            cancelTravel[0] = true;
            Entity canceledResult = travelPig.changeDimension(endLevel);
            boolean aliveAfterCancel = !travelPig.isRemoved();

            cancelTravel[0] = false;
            Entity allowedResult = travelPig.changeDimension(endLevel);
            if (allowedResult != null) {
                toCleanup.add(allowedResult);
            }
            watchingTravel[0] = false;
            activeTravelUuid[0] = null;

            JsonObject dimOut = new JsonObject();
            dimOut.addProperty("canceledReturnedNull", canceledResult == null);
            dimOut.addProperty("aliveAfterCancel", aliveAfterCancel);
            dimOut.addProperty("allowedReturnedNonNull", allowedResult != null);
            dimOut.addProperty("allowedDestDim", allowedResult == null ? "null" : allowedResult.level().dimension().location().toString());
            dimOut.addProperty("originalRemovedAfterAllow", travelPig.isRemoved());
            ctx.recordReturn("Entity.changeDimension", dimOut);
        } finally {
            watchingSleepInBed[0] = false;
            watchingSleepTime[0] = false;
            watchingPlayerTick[0] = false;
            watchingTravel[0] = false;
            activeTravelUuid[0] = null;
            MinecraftForge.EVENT_BUS.unregister(sleepInBedListener);
            MinecraftForge.EVENT_BUS.unregister(sleepTimeListener);
            MinecraftForge.EVENT_BUS.unregister(playerTickListener);
            MinecraftForge.EVENT_BUS.unregister(travelListener);
            TestHooks.reset();
            level.setDayTime(savedDayTime);
            for (Entity e : toCleanup) {
                if (!e.isRemoved()) {
                    e.discard();
                }
            }
            if (endLevel != null) {
                for (Entity e : endLevel.getEntities((Entity) null,
                        new AABB(ServerLevel.END_SPAWN_POINT).inflate(8.0), ent -> ent instanceof Pig)) {
                    e.discard();
                }
            }
            level.setBlock(bedHeadPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(bedFootPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(customBedPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(stoneBedPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static String formatSleepEither(Either<Player.BedSleepingProblem, Unit> either) {
        return either.map(p -> "LEFT:" + p.name(), u -> "RIGHT:OK");
    }

    // -------------------------------------------------------------------------
    // S15: Group 4 item/recipe/chunk/structure-fix conflicts:
    //   BucketItem#m_7718_, ItemStack#m_41638_, ItemStack#m_41735_,
    //   Recipe#m_7457_, LevelChunk#m_5685_, StructuresBecomeConfiguredFix#m_207723_ (P67a, P67b)
    // -------------------------------------------------------------------------
    private static void runS15ItemsRecipesChunk(ServerLevel level, ScenarioContext ctx) {
        BlockPos bucketPos = new BlockPos(1300, 100, 1300);
        BlockPos chunkBePos = new BlockPos(1302, 100, 1300);
        UUID eventArmorUuid = UUID.fromString("33333333-3333-4333-8333-333333333301");
        UUID nbtSpeedUuid = UUID.fromString("33333333-3333-4333-8333-333333333302");

        final boolean[] watchingSound = new boolean[]{false};
        final boolean[] watchingAttr = new boolean[]{false};

        Consumer<PlayLevelSoundEvent.AtPosition> soundListener = event -> {
            if (!watchingSound[0] || event.getLevel() != level) {
                return;
            }
            if (event.getPosition().distanceToSqr(Vec3.atCenterOf(bucketPos)) > 2.0D) {
                return;
            }
            JsonObject ev = new JsonObject();
            String soundId = event.getSound() == null ? "null" : event.getSound().value().getLocation().toString();
            ev.addProperty("sound", soundId);
            ev.addProperty("source", event.getSource().getName());
            ctx.recordEvent("PlayLevelSoundEvent.AtPosition", ev);
        };

        Consumer<ItemAttributeModifierEvent> attrListener = event -> {
            if (!watchingAttr[0] || event.getSlotType() != EquipmentSlot.MAINHAND) {
                return;
            }
            ItemStack st = event.getItemStack();
            if (st.is(TestMod.TEST_ATTR_TOOL.get())
                    || (st.is(Items.STICK) && st.hasTag() && st.getTag().contains("AttributeModifiers"))) {
                event.addModifier(
                        Attributes.ARMOR,
                        new AttributeModifier(eventArmorUuid, "forge_event_armor", 2.0D, AttributeModifier.Operation.ADDITION)
                );
            }
        };

        MinecraftForge.EVENT_BUS.addListener(soundListener);
        MinecraftForge.EVENT_BUS.addListener(attrListener);
        try {
            // 1. BucketItem#playEmptySound (m_7718_): P62 (FluidType.getSound BUCKET_EMPTY)
            watchingSound[0] = true;
            TestMod.TEST_CUSTOM_BUCKET.get().triggerPlayEmptySound(null, level, bucketPos);
            watchingSound[0] = false;
            JsonObject bucketOut = new JsonObject();
            bucketOut.addProperty("bucketFluid",
                    BuiltInRegistries.FLUID.getKey(TestMod.TEST_CUSTOM_BUCKET.get().getFluid()).toString());
            ctx.recordReturn("BucketItem.playEmptySound", bucketOut);

            // 2. ItemStack#getAttributeModifiers (m_41638_) & isCorrectToolForDrops (m_41735_): P63a, P63b, P64
            watchingAttr[0] = true;
            ItemStack boostedTool = new ItemStack(TestMod.TEST_ATTR_TOOL.get());
            boostedTool.getOrCreateTag().putBoolean("boost", true);
            boostedTool.getOrCreateTag().putBoolean("obsidian_ok", true);

            ItemStack plainTool = new ItemStack(TestMod.TEST_ATTR_TOOL.get());

            ItemStack stickWithNbt = new ItemStack(Items.STICK);
            stickWithNbt.addAttributeModifier(
                    Attributes.ATTACK_SPEED,
                    new AttributeModifier(nbtSpeedUuid, "nbt_speed", 1.0D, AttributeModifier.Operation.ADDITION),
                    EquipmentSlot.MAINHAND
            );

            JsonObject attrOut = new JsonObject();
            attrOut.add("boosted", summarizeAttributeModifiers(boostedTool.getAttributeModifiers(EquipmentSlot.MAINHAND)));
            attrOut.add("plain", summarizeAttributeModifiers(plainTool.getAttributeModifiers(EquipmentSlot.MAINHAND)));
            attrOut.add("nbtStick", summarizeAttributeModifiers(stickWithNbt.getAttributeModifiers(EquipmentSlot.MAINHAND)));
            attrOut.addProperty("obsidianOkTagged", boostedTool.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState()));
            attrOut.addProperty("obsidianOkPlain", plainTool.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState()));
            watchingAttr[0] = false;
            ctx.recordReturn("ItemStack.attrsAndTool", attrOut);

            // 3. Recipe#getRemainingItems (m_7457_): P65 (stack-sensitive crafting remainder)
            Recipe<SimpleContainer> dummyRecipe = new Recipe<>() {
                @Override
                public boolean matches(SimpleContainer container, Level lvl) {
                    return false;
                }

                @Override
                public ItemStack assemble(SimpleContainer container, RegistryAccess registryAccess) {
                    return ItemStack.EMPTY;
                }

                @Override
                public boolean canCraftInDimensions(int w, int h) {
                    return true;
                }

                @Override
                public ItemStack getResultItem(RegistryAccess registryAccess) {
                    return ItemStack.EMPTY;
                }

                @Override
                public ResourceLocation getId() {
                    return new ResourceLocation(TestMod.MOD_ID, "s15_dummy_recipe");
                }

                @Override
                public RecipeSerializer<?> getSerializer() {
                    return RecipeSerializer.SHAPELESS_RECIPE;
                }

                @Override
                public RecipeType<?> getType() {
                    return RecipeType.CRAFTING;
                }
            };
            SimpleContainer craftInv = new SimpleContainer(2);
            craftInv.setItem(0, taggedFuelRemainder(1, "recipe_r"));
            craftInv.setItem(1, new ItemStack(Items.WATER_BUCKET));
            NonNullList<ItemStack> remaining = dummyRecipe.getRemainingItems(craftInv);
            JsonObject recipeOut = new JsonObject();
            recipeOut.add("slot0", NbtJson.itemStack(remaining.get(0)));
            recipeOut.add("slot1", NbtJson.itemStack(remaining.get(1)));
            ctx.recordReturn("Recipe.getRemainingItems", recipeOut);

            // 4. LevelChunk#getBlockEntity (m_5685_): P66 (evict removed BE before IMMEDIATE creation)
            level.setBlock(chunkBePos, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
            LevelChunk chunk = level.getChunkAt(chunkBePos);
            BlockEntity be1 = chunk.getBlockEntity(chunkBePos, LevelChunk.EntityCreationType.IMMEDIATE);
            be1.setRemoved();
            BlockEntity be2 = chunk.getBlockEntity(chunkBePos, LevelChunk.EntityCreationType.IMMEDIATE);
            boolean recreatedNonNull = be2 != null;
            boolean recreatedFreshInstance = be2 != null && be2 != be1 && !be2.isRemoved();
            if (be2 != null) {
                be2.setRemoved();
            }
            BlockEntity be3Check = chunk.getBlockEntity(chunkBePos, LevelChunk.EntityCreationType.CHECK);

            JsonObject chunkOut = new JsonObject();
            chunkOut.addProperty("recreatedNonNull", recreatedNonNull);
            chunkOut.addProperty("recreatedFreshInstance", recreatedFreshInstance);
            chunkOut.addProperty("checkAfterRemovedIsNull", be3Check == null);
            ctx.recordReturn("LevelChunk.getBlockEntity", chunkOut);

            // 5. StructuresBecomeConfiguredFix#m_207723_: P67a (getStructureConversion) & P67b (checkStructureNamespace)
            JsonObject structOut = new JsonObject();
            structOut.addProperty("registeredConversion", runSingleStructureFix("rotcennoc_testmod:legacy_keep"));
            structOut.addProperty("moddedNamespacePassthrough", runSingleStructureFix("other_mod:custom_struct"));
            structOut.addProperty("vanillaTrivial", runSingleStructureFix("fortress"));
            ctx.recordReturn("StructuresBecomeConfiguredFix.forgeHooks", structOut);
        } finally {
            watchingSound[0] = false;
            watchingAttr[0] = false;
            MinecraftForge.EVENT_BUS.unregister(soundListener);
            MinecraftForge.EVENT_BUS.unregister(attrListener);
            level.setBlock(chunkBePos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    // -------------------------------------------------------------------------
    // S15b: StructuresBecomeConfiguredFix#m_207723_ P67c (D31 Fabric-priority conflict)
    // Forge prefixes unnamespaced unknown structure IDs with "unknown.";
    // Fabric passes them through bare. Isolated so D11 verifies P67c on Forge while
    // s15_items_recipes_chunk stays 100% PASS on Fabric+Artynis.
    // -------------------------------------------------------------------------
    private static void runS15bStructuresFix(ScenarioContext ctx) {
        JsonObject entryA = new JsonObject();
        entryA.addProperty("input", "unknown_unnamespaced_a");
        entryA.addProperty("output", runSingleStructureFix("unknown_unnamespaced_a"));
        ctx.recordReturn("StructuresBecomeConfiguredFix.unnamespacedA", entryA);

        JsonObject entryB = new JsonObject();
        entryB.addProperty("input", "unknown_unnamespaced_b");
        entryB.addProperty("output", runSingleStructureFix("unknown_unnamespaced_b"));
        ctx.recordReturn("StructuresBecomeConfiguredFix.unnamespacedB", entryB);
    }

    private static JsonArray summarizeAttributeModifiers(Multimap<Attribute, AttributeModifier> map) {
        List<String> rows = new ArrayList<>();
        for (Map.Entry<Attribute, AttributeModifier> e : map.entries()) {
            ResourceLocation attrId = BuiltInRegistries.ATTRIBUTE.getKey(e.getKey());
            AttributeModifier m = e.getValue();
            rows.add(attrId + "|" + m.getName() + "|" + m.getOperation().name() + "|" + NbtJson.d(m.getAmount()));
        }
        Collections.sort(rows);
        JsonArray arr = new JsonArray();
        for (String r : rows) {
            arr.add(r);
        }
        return arr;
    }

    private static String runSingleStructureFix(String inputId) {
        DataFixerBuilder builder = new DataFixerBuilder(2);
        builder.addSchema(1, (v, p) -> new Schema(v, p) {
            @Override
            public void registerTypes(Schema schema, Map<String, Supplier<TypeTemplate>> entityTypes,
                                      Map<String, Supplier<TypeTemplate>> blockEntityTypes) {
                schema.registerType(true, References.CHUNK, DSL::remainder);
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerEntities(Schema schema) {
                return Map.of();
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerBlockEntities(Schema schema) {
                return Map.of();
            }
        });
        Schema s2 = builder.addSchema(2, Schema::new);
        builder.addFixer(new StructuresBecomeConfiguredFix(s2));
        DataFixer fixer = builder.buildUnoptimized();

        CompoundTag start = new CompoundTag();
        start.putString("id", inputId);
        CompoundTag starts = new CompoundTag();
        starts.put(inputId, start);
        CompoundTag structures = new CompoundTag();
        structures.put("starts", starts);
        structures.put("References", new CompoundTag());
        CompoundTag chunk = new CompoundTag();
        chunk.put("structures", structures);
        try {
            Dynamic<Tag> out = fixer.update(References.CHUNK, new Dynamic<>(NbtOps.INSTANCE, chunk), 1, 2);
            CompoundTag outChunk = (CompoundTag) out.getValue();
            CompoundTag outStarts = outChunk.getCompound("structures").getCompound("starts");
            List<String> keys = new ArrayList<>(outStarts.getAllKeys());
            Collections.sort(keys);
            if (keys.isEmpty()) {
                return "EMPTY";
            }
            String k = keys.get(0);
            String innerId = outStarts.getCompound(k).getString("id");
            return k + "|" + innerId;
        } catch (IllegalStateException ex) {
            return "THREW:" + ex.getMessage();
        }
    }

    // -------------------------------------------------------------------------
    // S16: Forge reach distance rewrites in Container/Item/network interaction paths
    // -------------------------------------------------------------------------
    private static void runS16ReachServer(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        final BlockPos base = new BlockPos(1400, 100, 1400);
        for (int x = 1388; x <= 1412; x++) {
            for (int z = 1388; z <= 1412; z++) {
                level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 100; y <= 106; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        clearRegionEntities(level, new AABB(base).inflate(16.0));

        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000016"), "VerifierPlayer16"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1394.5, 100.0, 1400.5);
        player.setYRot(-90.0f);
        player.setXRot(0.0f);

        var blockReachAttr = player.getAttribute(ForgeMod.BLOCK_REACH.get());
        var entityReachAttr = player.getAttribute(ForgeMod.ENTITY_REACH.get());
        if (blockReachAttr == null || entityReachAttr == null) {
            throw new IllegalStateException("Forge reach attributes are missing on ServerPlayer");
        }
        double oldBlockReach = blockReachAttr.getBaseValue();
        double oldEntityReach = entityReachAttr.getBaseValue();

        final String[] phase = {"setup"};
        final BlockPos[] activeLeftClickPos = new BlockPos[1];
        final boolean[] cancelLeftClick = {false};
        final boolean[] denyUseBlock = {false};
        final boolean[] cancelSpecificInteract = {false};

        Consumer<PlayerInteractEvent.LeftClickBlock> leftClickListener = event -> {
            if (activeLeftClickPos[0] == null || !activeLeftClickPos[0].equals(event.getPos())) {
                return;
            }
            if (cancelLeftClick[0]) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
            if (denyUseBlock[0]) {
                event.setUseBlock(Event.Result.DENY);
            }
            JsonObject data = new JsonObject();
            data.addProperty("phase", phase[0]);
            data.add("pos", NbtJson.pos(event.getPos()));
            data.addProperty("face", event.getFace() == null ? "null" : event.getFace().getName());
            data.addProperty("action", event.getAction() == null ? "null" : event.getAction().name());
            data.addProperty("useBlock", event.getUseBlock().name());
            data.addProperty("useItem", event.getUseItem().name());
            data.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("PlayerInteractEvent.LeftClickBlock", data);
        };
        Consumer<PlayerInteractEvent.EntityInteractSpecific> specificListener = event -> {
            JsonObject data = new JsonObject();
            data.addProperty("phase", phase[0]);
            data.addProperty("entity", BuiltInRegistries.ENTITY_TYPE.getKey(event.getTarget().getType()).toString());
            data.addProperty("hand", event.getHand().name());
            data.addProperty("localX", NbtJson.f((float) event.getLocalPos().x));
            data.addProperty("localY", NbtJson.f((float) event.getLocalPos().y));
            data.addProperty("localZ", NbtJson.f((float) event.getLocalPos().z));
            if (cancelSpecificInteract[0]) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.SUCCESS);
            }
            data.addProperty("canceled", event.isCanceled());
            ctx.recordEvent("PlayerInteractEvent.EntityInteractSpecific", data);
        };
        MinecraftForge.EVENT_BUS.addListener(leftClickListener);
        MinecraftForge.EVENT_BUS.addListener(specificListener);

        TestHooks.reset();
        TestHooks.setSink((hookName, fields) -> {
            JsonObject data = NbtJson.fromMap(fields);
            data.addProperty("phase", phase[0]);
            ctx.recordEvent(hookName, data);
        });

        Sheep sheep = null;
        try {
            // Container#stillValidBlockEntity: default uses 8, Forge uses BLOCK_REACH + 3.5.
            BlockPos chestPos = new BlockPos(1404, 100, 1400);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            BlockEntity chest = level.getBlockEntity(chestPos);
            if (chest == null) {
                throw new IllegalStateException("missing chest block entity");
            }
            JsonObject containerRet = new JsonObject();
            player.setPos(1397.5, 100.0, 1400.5);
            containerRet.addProperty("defaultNear", Container.stillValidBlockEntity(chest, player));
            player.setPos(1394.5, 100.0, 1400.5);
            containerRet.addProperty("defaultFar", Container.stillValidBlockEntity(chest, player));
            blockReachAttr.setBaseValue(10.0);
            containerRet.addProperty("boostedFar", Container.stillValidBlockEntity(chest, player));
            blockReachAttr.setBaseValue(1.0);
            player.setPos(1397.5, 100.0, 1400.5);
            containerRet.addProperty("reducedNear", Container.stillValidBlockEntity(chest, player));
            blockReachAttr.setBaseValue(10.0);
            ctx.recordReturn("Container.stillValidBlockEntity", containerRet);

            // Item#getPlayerPOVHitResult: vanilla ray length is 5.0, Forge derives it from BLOCK_REACH.
            player.setPos(1394.5, 100.0, 1400.5);
            player.setYRot(-90.0f);
            player.setXRot(0.0f);
            BlockPos rayFarPos = new BlockPos(1402, 101, 1400);
            BlockPos rayNearPos = new BlockPos(1398, 101, 1400);
            level.setBlock(rayFarPos, Blocks.STONE.defaultBlockState(), 3);
            JsonObject rayRet = new JsonObject();
            blockReachAttr.setBaseValue(10.0);
            rayRet.addProperty("boostedFar", describeHit(invokePlayerRaycast(level, player), rayFarPos));
            blockReachAttr.setBaseValue(1.0);
            level.setBlock(rayFarPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(rayNearPos, Blocks.STONE.defaultBlockState(), 3);
            rayRet.addProperty("reducedNear", describeHit(invokePlayerRaycast(level, player), rayNearPos));
            blockReachAttr.setBaseValue(10.0);
            level.setBlock(rayNearPos, Blocks.AIR.defaultBlockState(), 3);
            ctx.recordReturn("Item.getPlayerPOVHitResult", rayRet);

            // ServerGamePacketListenerImpl#handleUseItemOn: eye-to-center reach uses Forge attributes.
            BlockPos leverBase = new BlockPos(1401, 100, 1400);
            BlockPos leverPos = new BlockPos(1401, 101, 1400);
            level.setBlock(leverBase, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(leverPos, Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.POWERED, false), 3);
            player.setPos(1394.5, 100.0, 1400.5);
            player.setYRot(-90.0f);
            player.setXRot(0.0f);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            BlockHitResult leverHit = new BlockHitResult(Vec3.atCenterOf(leverPos), Direction.UP, leverPos, false);
            player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, leverHit, 0));
            JsonObject useRet = new JsonObject();
            useRet.addProperty("boostedPowered", level.getBlockState(leverPos).getValue(BlockStateProperties.POWERED));
            useRet.addProperty("boostedState", BuiltInRegistries.BLOCK.getKey(level.getBlockState(leverPos).getBlock()).toString());
            ctx.recordReturn("ServerGamePacketListenerImpl.handleUseItemOn", useRet);

            // ServerGamePacketListenerImpl#handleInteract: raw entity reach plus EntityInteractSpecific hook.
            sheep = EntityType.SHEEP.create(level);
            sheep.setPos(1402.0, 100.0, 1400.5);
            sheep.setNoGravity(true);
            sheep.setNoAi(true);
            sheep.setColor(DyeColor.WHITE);
            level.addFreshEntity(sheep);
            entityReachAttr.setBaseValue(10.0);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.RED_DYE));
            player.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(sheep, false, InteractionHand.MAIN_HAND));
            JsonObject interactRet = new JsonObject();
            interactRet.addProperty("boostedColor", sheep.getColor().getName());
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BLUE_DYE));
            phase[0] = "cancel_specific";
            cancelSpecificInteract[0] = true;
            Vec3 specificHit = sheep.getBoundingBox().getCenter();
            player.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(sheep, false, InteractionHand.MAIN_HAND, specificHit));
            interactRet.addProperty("specificCanceledColor", sheep.getColor().getName());
            cancelSpecificInteract[0] = false;
            phase[0] = "setup";
            ctx.recordReturn("ServerGamePacketListenerImpl.handleInteract", interactRet);

            // ServerPlayerGameMode#handleBlockBreakAction: reach, cancellation, and useBlock gating.
            BlockPos torchFarPos = new BlockPos(1401, 101, 1401);
            level.setBlock(new BlockPos(1401, 100, 1401), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(torchFarPos, Blocks.TORCH.defaultBlockState(), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.gameMode.handleBlockBreakAction(torchFarPos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                    Direction.UP, level.getMaxBuildHeight(), 0);
            JsonObject breakRet = new JsonObject();
            breakRet.addProperty("boostedTorchAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(torchFarPos).getBlock()).toString());

            BlockPos torchCancelPos = new BlockPos(1398, 101, 1401);
            level.setBlock(new BlockPos(1398, 100, 1401), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(torchCancelPos, Blocks.TORCH.defaultBlockState(), 3);
            phase[0] = "cancel_left_click";
            activeLeftClickPos[0] = torchCancelPos;
            cancelLeftClick[0] = true;
            player.gameMode.handleBlockBreakAction(torchCancelPos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                    Direction.UP, level.getMaxBuildHeight(), 1);
            breakRet.addProperty("cancelTorchAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(torchCancelPos).getBlock()).toString());
            cancelLeftClick[0] = false;
            activeLeftClickPos[0] = null;

            BlockPos testAttackPos = new BlockPos(1398, 100, 1402);
            level.setBlock(testAttackPos, TestMod.TEST_BREAK_BLOCK.get().defaultBlockState(), 3);
            phase[0] = "deny_use_block";
            activeLeftClickPos[0] = testAttackPos;
            denyUseBlock[0] = true;
            player.gameMode.handleBlockBreakAction(testAttackPos, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                    Direction.UP, level.getMaxBuildHeight(), 2);
            breakRet.addProperty("denyTestBlockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(testAttackPos).getBlock()).toString());
            denyUseBlock[0] = false;
            activeLeftClickPos[0] = null;
            phase[0] = "setup";
            ctx.recordReturn("ServerPlayerGameMode.handleBlockBreakAction", breakRet);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(leftClickListener);
            MinecraftForge.EVENT_BUS.unregister(specificListener);
            TestHooks.reset();
            blockReachAttr.setBaseValue(oldBlockReach);
            entityReachAttr.setBaseValue(oldEntityReach);
            if (sheep != null) {
                sheep.discard();
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static BlockHitResult invokePlayerRaycast(Level level, Player player) {
        ReflectiveOperationException last = null;
        for (String name : new String[]{"getPlayerPOVHitResult", "m_41435_", "method_7872"}) {
            try {
                Method m = Item.class.getDeclaredMethod(name, Level.class, Player.class, ClipContext.Fluid.class);
                m.setAccessible(true);
                return (BlockHitResult) m.invoke(null, level, player, ClipContext.Fluid.NONE);
            } catch (ReflectiveOperationException e) {
                last = e;
            }
        }
        throw new IllegalStateException("Unable to invoke Item.getPlayerPOVHitResult", last);
    }

    private static String describeHit(BlockHitResult hit, BlockPos expectedPos) {
        return hit.getType().name() + "|" + hit.getBlockPos().toShortString() + "|" + (hit.getBlockPos().equals(expectedPos));
    }

    // -------------------------------------------------------------------------
    // S17: LootingEnchantFunction#m_7372_ (run) & LootItemRandomChanceWithLootingCondition#test
    //      (Task 23 looting group: Forge LootContext#getLootingModifier replacement)
    // -------------------------------------------------------------------------
    private static void runS17LootingModifier(ServerLevel level, ScenarioContext ctx) {
        Sheep target = EntityType.SHEEP.create(level);
        Sheep killer = EntityType.SHEEP.create(level);
        if (target == null || killer == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        target.setPos(1400.5, 100.0, 1400.5);
        killer.setPos(1401.5, 100.0, 1400.5);
        target.setNoAi(true);
        killer.setNoAi(true);
        level.addFreshEntity(target);
        level.addFreshEntity(killer);
        UUID targetId = target.getUUID();

        final boolean[] boost = new boolean[1];
        final int[] events = new int[1];
        final int[] lastOriginal = new int[1];
        Consumer<LootingLevelEvent> listener = event -> {
            if (!targetId.equals(event.getEntity().getUUID())) {
                return;
            }
            events[0]++;
            lastOriginal[0] = event.getLootingLevel();
            if (boost[0]) {
                event.setLootingLevel(3);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            DamageSource source = level.damageSources().mobAttack(killer);
            LootParams withKillerParams = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, target)
                    .withParameter(LootContextParams.ORIGIN, target.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, source)
                    .withOptionalParameter(LootContextParams.KILLER_ENTITY, killer)
                    .create(LootContextParamSets.ENTITY);
            LootContext withKiller = new LootContext.Builder(withKillerParams)
                    .withOptionalRandomSeed(20261226L).create(null);
            LootParams noKillerParams = new LootParams.Builder(level)
                    .withParameter(LootContextParams.THIS_ENTITY, target)
                    .withParameter(LootContextParams.ORIGIN, target.position())
                    .withParameter(LootContextParams.DAMAGE_SOURCE, source)
                    .create(LootContextParamSets.ENTITY);
            LootContext noKiller = new LootContext.Builder(noKillerParams)
                    .withOptionalRandomSeed(20261226L).create(null);

            LootItemFunction lootingFn = LootingEnchantFunction
                    .lootingMultiplier(ConstantValue.exactly(1.0F)).setLimit(10).build();
            LootItemCondition chanceCondition = LootItemRandomChanceWithLootingCondition
                    .randomChanceAndLootingBoost(0.0F, 1.0F).build();

            // Case 1: no listener boost, living killer (looting 0) -> unchanged in Forge and vanilla
            boost[0] = false;
            events[0] = 0;
            lastOriginal[0] = -1;
            ItemStack plainStack = lootingFn.apply(new ItemStack(Items.DIAMOND), withKiller);
            int plainEventsAfterFn = events[0];
            int plainOriginalAfterFn = lastOriginal[0];
            boolean plainChance = chanceCondition.test(withKiller);
            JsonObject plainRes = new JsonObject();
            plainRes.addProperty("count", plainStack.getCount());
            plainRes.addProperty("eventsAfterFunction", plainEventsAfterFn);
            plainRes.addProperty("eventOriginalAfterFunction", plainOriginalAfterFn);
            plainRes.addProperty("chance", plainChance);
            plainRes.addProperty("eventsAfterCondition", events[0]);
            plainRes.addProperty("eventOriginalAfterCondition", lastOriginal[0]);
            ctx.recordReturn("S17.looting.no_boost", plainRes);

            // Case 2: listener boosts looting to 3, living killer
            boost[0] = true;
            events[0] = 0;
            lastOriginal[0] = -1;
            ItemStack boostedStack = lootingFn.apply(new ItemStack(Items.DIAMOND), withKiller);
            int boostedEventsAfterFn = events[0];
            int boostedOriginalAfterFn = lastOriginal[0];
            boolean boostedChance = chanceCondition.test(withKiller);
            JsonObject boostedRes = new JsonObject();
            boostedRes.addProperty("count", boostedStack.getCount());
            boostedRes.addProperty("eventsAfterFunction", boostedEventsAfterFn);
            boostedRes.addProperty("eventOriginalAfterFunction", boostedOriginalAfterFn);
            boostedRes.addProperty("chance", boostedChance);
            boostedRes.addProperty("eventsAfterCondition", events[0]);
            boostedRes.addProperty("eventOriginalAfterCondition", lastOriginal[0]);
            ctx.recordReturn("S17.looting.boosted_with_killer", boostedRes);

            // Case 3: listener boosts looting to 3, no KILLER_ENTITY parameter
            events[0] = 0;
            lastOriginal[0] = -1;
            ItemStack noKillerStack = lootingFn.apply(new ItemStack(Items.DIAMOND), noKiller);
            int noKillerEventsAfterFn = events[0];
            int noKillerOriginalAfterFn = lastOriginal[0];
            boolean noKillerChance = chanceCondition.test(noKiller);
            JsonObject noKillerRes = new JsonObject();
            noKillerRes.addProperty("count", noKillerStack.getCount());
            noKillerRes.addProperty("eventsAfterFunction", noKillerEventsAfterFn);
            noKillerRes.addProperty("eventOriginalAfterFunction", noKillerOriginalAfterFn);
            noKillerRes.addProperty("chance", noKillerChance);
            noKillerRes.addProperty("eventsAfterCondition", events[0]);
            noKillerRes.addProperty("eventOriginalAfterCondition", lastOriginal[0]);
            ctx.recordReturn("S17.looting.boosted_no_killer", noKillerRes);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            target.discard();
            killer.discard();
        }
    }

    // -------------------------------------------------------------------------
    // S18: AbstractHurtingProjectile#m_8119_ (tick) & ThrowableProjectile#m_8119_ (tick)
    //      (Task 23 projectile group: Forge ForgeEventFactory.onProjectileImpact gate)
    // -------------------------------------------------------------------------
    private static void runS18ProjectileImpact(ServerLevel level, ScenarioContext ctx) {
        BlockPos wallPos = new BlockPos(1400, 100, 1402);
        BlockPos firePos = new BlockPos(1400, 100, 1401);
        level.setBlock(wallPos, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);

        final boolean[] active = new boolean[1];
        final boolean[] cancel = new boolean[1];
        final int[] events = new int[1];
        final String[] lastRay = new String[1];
        Consumer<ProjectileImpactEvent> listener = event -> {
            if (!active[0]) {
                return;
            }
            events[0]++;
            lastRay[0] = event.getRayTraceResult().getType().name();
            if (cancel[0]) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            // Case 1: snowball, event allowed -> onHit runs and discards the snowball
            Snowball snowball = EntityType.SNOWBALL.create(level);
            if (snowball == null) {
                throw new IllegalStateException("failed to create snowball");
            }
            snowball.setPos(1400.5, 100.5, 1400.5);
            snowball.setNoGravity(true);
            snowball.setDeltaMovement(0.0, 0.0, 0.6);
            level.addFreshEntity(snowball);
            active[0] = true;
            cancel[0] = false;
            events[0] = 0;
            lastRay[0] = "NONE";
            for (int i = 0; i < 10 && !snowball.isRemoved(); i++) {
                snowball.tick();
            }
            JsonObject sbAllow = new JsonObject();
            sbAllow.addProperty("removed", snowball.isRemoved());
            sbAllow.addProperty("events", events[0]);
            sbAllow.addProperty("lastRay", lastRay[0]);
            ctx.recordReturn("S18.snowball.allow", sbAllow);
            active[0] = false;
            if (!snowball.isRemoved()) {
                snowball.discard();
            }

            // Case 2: snowball, event canceled -> onHit skipped, snowball survives
            Snowball snowball2 = EntityType.SNOWBALL.create(level);
            if (snowball2 == null) {
                throw new IllegalStateException("failed to create snowball");
            }
            snowball2.setPos(1400.5, 100.5, 1400.5);
            snowball2.setNoGravity(true);
            snowball2.setDeltaMovement(0.0, 0.0, 0.6);
            level.addFreshEntity(snowball2);
            active[0] = true;
            cancel[0] = true;
            events[0] = 0;
            lastRay[0] = "NONE";
            for (int i = 0; i < 10 && !snowball2.isRemoved(); i++) {
                snowball2.tick();
            }
            JsonObject sbCancel = new JsonObject();
            sbCancel.addProperty("removed", snowball2.isRemoved());
            sbCancel.addProperty("events", events[0]);
            sbCancel.addProperty("lastRay", lastRay[0]);
            ctx.recordReturn("S18.snowball.cancel", sbCancel);
            active[0] = false;
            if (!snowball2.isRemoved()) {
                snowball2.discard();
            }

            // Case 3: small fireball, event allowed -> onHit runs and discards the fireball
            SmallFireball fireball = EntityType.SMALL_FIREBALL.create(level);
            if (fireball == null) {
                throw new IllegalStateException("failed to create small fireball");
            }
            fireball.setPos(1400.5, 100.5, 1400.5);
            fireball.setDeltaMovement(0.0, 0.0, 0.6);
            level.addFreshEntity(fireball);
            active[0] = true;
            cancel[0] = false;
            events[0] = 0;
            lastRay[0] = "NONE";
            for (int i = 0; i < 10 && !fireball.isRemoved(); i++) {
                fireball.tick();
            }
            JsonObject fbAllow = new JsonObject();
            fbAllow.addProperty("removed", fireball.isRemoved());
            fbAllow.addProperty("events", events[0]);
            fbAllow.addProperty("lastRay", lastRay[0]);
            ctx.recordReturn("S18.small_fireball.allow", fbAllow);
            active[0] = false;
            if (!fireball.isRemoved()) {
                fireball.discard();
            }
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);

            // Case 4: small fireball, event canceled -> onHit skipped, fireball survives
            SmallFireball fireball2 = EntityType.SMALL_FIREBALL.create(level);
            if (fireball2 == null) {
                throw new IllegalStateException("failed to create small fireball");
            }
            fireball2.setPos(1400.5, 100.5, 1400.5);
            fireball2.setDeltaMovement(0.0, 0.0, 0.6);
            level.addFreshEntity(fireball2);
            active[0] = true;
            cancel[0] = true;
            events[0] = 0;
            lastRay[0] = "NONE";
            for (int i = 0; i < 10 && !fireball2.isRemoved(); i++) {
                fireball2.tick();
            }
            JsonObject fbCancel = new JsonObject();
            fbCancel.addProperty("removed", fireball2.isRemoved());
            fbCancel.addProperty("events", events[0]);
            fbCancel.addProperty("lastRay", lastRay[0]);
            ctx.recordReturn("S18.small_fireball.cancel", fbCancel);
            active[0] = false;
            if (!fireball2.isRemoved()) {
                fireball2.discard();
            }
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(wallPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    // -------------------------------------------------------------------------
    // S19: Animal#m_27563_ (spawnChildFromBreeding) (Task 23 animal group:
    //      Forge BabyEntitySpawnEvent insertion)
    // -------------------------------------------------------------------------
    private static void runS19AnimalBreeding(ServerLevel level, ScenarioContext ctx) {
        BlockPos base = new BlockPos(1400, 100, 1400);
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);

        final boolean[] active = new boolean[1];
        final String[] mode = new String[1];
        final int[] events = new int[1];
        final String[] lastChild = new String[1];
        Consumer<BabyEntitySpawnEvent> listener = event -> {
            if (!active[0]) {
                return;
            }
            events[0]++;
            AgeableMob proposed = event.getChild();
            lastChild[0] = proposed == null
                    ? "null"
                    : BuiltInRegistries.ENTITY_TYPE.getKey(proposed.getType()).toString();
            if ("cancel".equals(mode[0])) {
                event.setCanceled(true);
            } else if ("null_child".equals(mode[0])) {
                event.setChild(null);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            runAnimalBreedingCase(level, ctx, base, box, active, mode, events, lastChild,
                    "allow", "S19.breeding.allow");
            runAnimalBreedingCase(level, ctx, base, box, active, mode, events, lastChild,
                    "cancel", "S19.breeding.cancel");
            runAnimalBreedingCase(level, ctx, base, box, active, mode, events, lastChild,
                    "null_child", "S19.breeding.null_child");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            cleanupBreedingArea(level, box);
        }
    }

    private static void runAnimalBreedingCase(ServerLevel level, ScenarioContext ctx, BlockPos base, AABB box,
                                              boolean[] active, String[] mode, int[] events, String[] lastChild,
                                              String caseMode, String recordName) {
        cleanupBreedingArea(level, box);
        Sheep parent = EntityType.SHEEP.create(level);
        Sheep partner = EntityType.SHEEP.create(level);
        if (parent == null || partner == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        parent.setPos(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
        partner.setPos(base.getX() + 1.5, base.getY(), base.getZ() + 0.5);
        parent.setNoAi(true);
        partner.setNoAi(true);
        parent.setInLove(null);
        partner.setInLove(null);
        level.addFreshEntity(parent);
        level.addFreshEntity(partner);
        active[0] = true;
        mode[0] = caseMode;
        events[0] = 0;
        lastChild[0] = "NONE";
        try {
            parent.spawnChildFromBreeding(level, partner);
            int babies = 0;
            for (Sheep sheep : level.getEntitiesOfClass(Sheep.class, box, e -> e != parent && e != partner)) {
                if (sheep.isBaby()) {
                    babies++;
                }
            }
            JsonObject data = new JsonObject();
            data.addProperty("babies", babies);
            data.addProperty("parentAge", parent.getAge());
            data.addProperty("partnerAge", partner.getAge());
            data.addProperty("parentInLove", parent.isInLove());
            data.addProperty("partnerInLove", partner.isInLove());
            data.addProperty("events", events[0]);
            data.addProperty("lastChild", lastChild[0]);
            ctx.recordReturn(recordName, data);
        } finally {
            active[0] = false;
            cleanupBreedingArea(level, box);
        }
    }

    private static void cleanupBreedingArea(ServerLevel level, AABB box) {
        for (Entity e : level.getEntities((Entity) null, box, ent -> ent instanceof Sheep || ent instanceof ExperienceOrb)) {
            e.discard();
        }
    }

    // -------------------------------------------------------------------------
    // S20: PersistentEntitySectionManager#m_157538_ (addEntity)
    //      (Task 23 persistent_entity group: Forge EntityJoinLevelEvent gate)
    // -------------------------------------------------------------------------
    private static void runS20PersistentEntityAdd(ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        final boolean[] active = new boolean[1];
        final boolean[] cancel = new boolean[1];
        final int[] events = new int[1];
        final String[] lastType = new String[1];
        Consumer<EntityJoinLevelEvent> listener = event -> {
            if (!active[0]) {
                return;
            }
            events[0]++;
            lastType[0] = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();
            if (cancel[0]) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            // Case 1: event allowed -> entity is added
            Sheep sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(1400.5, 100.0, 1400.5);
            sheep.setNoAi(true);
            active[0] = true;
            cancel[0] = false;
            events[0] = 0;
            lastType[0] = "NONE";
            boolean added = level.addFreshEntity(sheep);
            JsonObject allow = new JsonObject();
            allow.addProperty("added", added);
            allow.addProperty("events", events[0]);
            allow.addProperty("lastType", lastType[0]);
            ctx.recordReturn("S20.entity_add.allow", allow);
            active[0] = false;
            if (!sheep.isRemoved()) {
                sheep.discard();
            }

            // Case 2: event canceled -> entity is not added
            Sheep sheep2 = EntityType.SHEEP.create(level);
            if (sheep2 == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep2.setPos(1400.5, 100.0, 1400.5);
            sheep2.setNoAi(true);
            active[0] = true;
            cancel[0] = true;
            events[0] = 0;
            lastType[0] = "NONE";
            boolean added2 = level.addFreshEntity(sheep2);
            JsonObject cancelRes = new JsonObject();
            cancelRes.addProperty("added", added2);
            cancelRes.addProperty("events", events[0]);
            cancelRes.addProperty("lastType", lastType[0]);
            ctx.recordReturn("S20.entity_add.cancel", cancelRes);
            active[0] = false;
            if (!sheep2.isRemoved()) {
                sheep2.discard();
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            cleanupBreedingArea(level, box);
        }
    }

    // -------------------------------------------------------------------------
    // S21: Player#m_36281_ (getDestroySpeed)
    //      (Task 23 player_speed group: Forge BreakSpeed event on return)
    // -------------------------------------------------------------------------
    private static void runS21PlayerBreakSpeed(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000021"), "VerifierPlayer21"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);
        player.setOnGround(true);

        final boolean[] active = new boolean[1];
        final boolean[] setSpeed = new boolean[1];
        final int[] events = new int[1];
        final float[] lastOriginal = new float[1];
        Consumer<PlayerEvent.BreakSpeed> listener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            events[0]++;
            lastOriginal[0] = event.getOriginalSpeed();
            if (setSpeed[0]) {
                event.setNewSpeed(7.5F);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            BlockState stone = Blocks.STONE.defaultBlockState();
            // Case 1: listener observes only
            active[0] = true;
            setSpeed[0] = false;
            events[0] = 0;
            lastOriginal[0] = -1.0F;
            float speedAllow = player.getDestroySpeed(stone);
            JsonObject allow = new JsonObject();
            allow.addProperty("speed", NbtJson.f(speedAllow));
            allow.addProperty("events", events[0]);
            allow.addProperty("eventOriginal", NbtJson.f(lastOriginal[0]));
            ctx.recordReturn("S21.break_speed.allow", allow);

            // Case 2: listener overrides speed
            setSpeed[0] = true;
            events[0] = 0;
            lastOriginal[0] = -1.0F;
            float speedSet = player.getDestroySpeed(stone);
            JsonObject set = new JsonObject();
            set.addProperty("speed", NbtJson.f(speedSet));
            set.addProperty("events", events[0]);
            set.addProperty("eventOriginal", NbtJson.f(lastOriginal[0]));
            ctx.recordReturn("S21.break_speed.set", set);
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            player.discard();
        }
    }

    // -------------------------------------------------------------------------
    // S22: BowItem#m_5551_ (releaseUsing)
    //      (Task 23 bow group: Forge ArrowLooseEvent, flag1 isInfinite, customArrow)
    // -------------------------------------------------------------------------
    private static void runS22BowRelease(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000022"), "VerifierPlayer22"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);

        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final int[] lastCharge = new int[1];
        final boolean[] lastAmmo = new boolean[1];
        Consumer<ArrowLooseEvent> listener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            events[0]++;
            lastCharge[0] = event.getCharge();
            lastAmmo[0] = event.hasAmmo();
            if (mode[0] == 1) {
                event.setCanceled(true);
            } else if (mode[0] == 2) {
                event.setCharge(20);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            BowItem bowItem = (BowItem) Items.BOW;

            // Case 1: full charge, one arrow, observe only
            clearArrows(level, box);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            active[0] = true;
            mode[0] = 0;
            events[0] = 0;
            lastCharge[0] = -99;
            lastAmmo[0] = false;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            ctx.recordReturn("S22.bow.observe", describeBow(level, box, player, events[0], lastCharge[0], lastAmmo[0]));

            // Case 2: listener cancels
            clearArrows(level, box);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            mode[0] = 1;
            events[0] = 0;
            lastCharge[0] = -99;
            lastAmmo[0] = false;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            ctx.recordReturn("S22.bow.cancel", describeBow(level, box, player, events[0], lastCharge[0], lastAmmo[0]));

            // Case 3: charge too low (2) but listener sets charge 20
            clearArrows(level, box);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            mode[0] = 2;
            events[0] = 0;
            lastCharge[0] = -99;
            lastAmmo[0] = false;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 2);
            ctx.recordReturn("S22.bow.charge_override", describeBow(level, box, player, events[0], lastCharge[0], lastAmmo[0]));

            // Case 4: no ammo, survival
            clearArrows(level, box);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            mode[0] = 0;
            events[0] = 0;
            lastCharge[0] = -99;
            lastAmmo[0] = false;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            ctx.recordReturn("S22.bow.no_ammo", describeBow(level, box, player, events[0], lastCharge[0], lastAmmo[0]));

            // Case 5: infinity bow, no arrows in inventory
            clearArrows(level, box);
            player.getInventory().clearContent();
            ItemStack infinityBow = new ItemStack(Items.BOW);
            infinityBow.enchant(Enchantments.INFINITY_ARROWS, 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, infinityBow);
            mode[0] = 0;
            events[0] = 0;
            lastCharge[0] = -99;
            lastAmmo[0] = false;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            ctx.recordReturn("S22.bow.infinity", describeBow(level, box, player, events[0], lastCharge[0], lastAmmo[0]));
            active[0] = false;
            clearArrows(level, box);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            player.discard();
            clearArrows(level, box);
        }
    }

    private static JsonObject describeBow(ServerLevel level, AABB box, ServerPlayer player, int events, int lastCharge, boolean lastAmmo) {
        List<AbstractArrow> arrows = new ArrayList<>(level.getEntitiesOfClass(AbstractArrow.class, box));
        arrows.sort(Comparator.<AbstractArrow>comparingDouble(Entity::getX).thenComparingDouble(Entity::getZ));
        JsonObject obj = new JsonObject();
        obj.addProperty("arrows", arrows.size());
        if (!arrows.isEmpty()) {
            AbstractArrow arrow = arrows.get(0);
            obj.addProperty("crit", arrow.isCritArrow());
            obj.addProperty("pickup", arrow.pickup.name());
        } else {
            obj.addProperty("crit", false);
            obj.addProperty("pickup", "NONE");
        }
        obj.addProperty("arrowsLeft", countItem(player, Items.ARROW));
        obj.addProperty("events", events);
        obj.addProperty("lastCharge", lastCharge);
        obj.addProperty("lastAmmo", lastAmmo);
        return obj;
    }

    private static int countItem(ServerPlayer player, Item item) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static void clearArrows(ServerLevel level, AABB box) {
        for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, box)) {
            arrow.discard();
        }
    }

    // -------------------------------------------------------------------------
    // S23: ItemEntity#m_6123_ (playerTouch)
    //      (Task 23 pickup group: Forge EntityItemPickupEvent and ItemPickupEvent)
    // -------------------------------------------------------------------------
    private static void runS23ItemPickup(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000023"), "VerifierPlayer23"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);

        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] pickupEvents = new int[1];
        final int[] itemPickupEvents = new int[1];
        final int[] lastCopyCount = new int[1];
        Consumer<EntityItemPickupEvent> pickupListener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            pickupEvents[0]++;
            if (mode[0] == 1) {
                event.setCanceled(true);
            } else if (mode[0] == 2) {
                event.setResult(Event.Result.ALLOW);
            }
        };
        Consumer<PlayerEvent.ItemPickupEvent> itemListener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            itemPickupEvents[0]++;
            lastCopyCount[0] = event.getStack().getCount();
        };
        MinecraftForge.EVENT_BUS.addListener(pickupListener);
        MinecraftForge.EVENT_BUS.addListener(itemListener);
        try {
            // Case 1: observe
            clearRegionEntities(level, box);
            player.getInventory().clearContent();
            active[0] = true;
            mode[0] = 0;
            pickupEvents[0] = 0;
            itemPickupEvents[0] = 0;
            lastCopyCount[0] = -1;
            ItemEntity item = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 3));
            item.setPickUpDelay(0);
            item.playerTouch(player);
            ctx.recordReturn("S23.pickup.observe", describePickup(player, item, pickupEvents[0], itemPickupEvents[0], lastCopyCount[0]));
            item.discard();

            // Case 2: listener cancels pickup
            clearRegionEntities(level, box);
            player.getInventory().clearContent();
            mode[0] = 1;
            pickupEvents[0] = 0;
            itemPickupEvents[0] = 0;
            lastCopyCount[0] = -1;
            ItemEntity item2 = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 2));
            item2.setPickUpDelay(0);
            item2.playerTouch(player);
            ctx.recordReturn("S23.pickup.cancel", describePickup(player, item2, pickupEvents[0], itemPickupEvents[0], lastCopyCount[0]));
            item2.discard();

            // Case 3: listener sets result ALLOW
            clearRegionEntities(level, box);
            player.getInventory().clearContent();
            mode[0] = 2;
            pickupEvents[0] = 0;
            itemPickupEvents[0] = 0;
            lastCopyCount[0] = -1;
            ItemEntity item3 = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 2));
            item3.setPickUpDelay(0);
            item3.playerTouch(player);
            ctx.recordReturn("S23.pickup.allow", describePickup(player, item3, pickupEvents[0], itemPickupEvents[0], lastCopyCount[0]));
            item3.discard();

            // Case 4: pickup delay blocks pickup
            clearRegionEntities(level, box);
            player.getInventory().clearContent();
            mode[0] = 0;
            pickupEvents[0] = 0;
            itemPickupEvents[0] = 0;
            lastCopyCount[0] = -1;
            ItemEntity item4 = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 2));
            item4.setPickUpDelay(20);
            item4.playerTouch(player);
            ctx.recordReturn("S23.pickup.delay", describePickup(player, item4, pickupEvents[0], itemPickupEvents[0], lastCopyCount[0]));
            item4.discard();
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(pickupListener);
            MinecraftForge.EVENT_BUS.unregister(itemListener);
            player.discard();
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject describePickup(ServerPlayer player, ItemEntity item, int pickupEvents, int itemPickupEvents, int lastCopyCount) {
        JsonObject obj = new JsonObject();
        obj.addProperty("invDiamonds", countItem(player, Items.DIAMOND));
        obj.addProperty("removed", item.isRemoved());
        obj.addProperty("pickupEvents", pickupEvents);
        obj.addProperty("itemPickupEvents", itemPickupEvents);
        obj.addProperty("copyCount", lastCopyCount);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S24: Explosion#m_46061_ (explode)
    //      (Task 23 explosion group: Forge ExplosionEvent.Detonate)
    // -------------------------------------------------------------------------
    private static void runS24ExplosionDetonate(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        final boolean[] active = new boolean[1];
        final boolean[] clearEntities = new boolean[1];
        final int[] events = new int[1];
        final int[] lastEntities = new int[1];
        final int[] lastBlocks = new int[1];
        Consumer<ExplosionEvent.Detonate> listener = event -> {
            if (!active[0] || event.getLevel() != level) {
                return;
            }
            events[0]++;
            lastEntities[0] = event.getAffectedEntities().size();
            lastBlocks[0] = event.getAffectedBlocks().size();
            if (clearEntities[0]) {
                event.getAffectedEntities().clear();
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        Sheep sheep = null;
        Sheep sheep2 = null;
        try {
            clearRegionEntities(level, box);
            // Case 1: observe
            sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(1400.9, 100.0, 1400.5);
            sheep.setNoAi(true);
            level.addFreshEntity(sheep);
            active[0] = true;
            clearEntities[0] = false;
            events[0] = 0;
            lastEntities[0] = -1;
            lastBlocks[0] = -1;
            float healthBefore = sheep.getHealth();
            Explosion explosion = level.explode(null, 1400.5, 100.0, 1400.5, 1.0F, false, Level.ExplosionInteraction.NONE);
            JsonObject observe = new JsonObject();
            observe.addProperty("events", events[0]);
            observe.addProperty("entities", lastEntities[0]);
            observe.addProperty("explosionPresent", explosion != null);
            observe.addProperty("sheepDamaged", sheep.getHealth() < healthBefore);
            ctx.recordReturn("S24.explosion.observe", observe);
            sheep.discard();
            clearRegionEntities(level, box);

            // Case 2: listener clears affected entities
            sheep2 = EntityType.SHEEP.create(level);
            if (sheep2 == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep2.setPos(1400.9, 100.0, 1400.5);
            sheep2.setNoAi(true);
            level.addFreshEntity(sheep2);
            clearEntities[0] = true;
            events[0] = 0;
            lastEntities[0] = -1;
            lastBlocks[0] = -1;
            float health2Before = sheep2.getHealth();
            level.explode(null, 1400.5, 100.0, 1400.5, 1.0F, false, Level.ExplosionInteraction.NONE);
            JsonObject cleared = new JsonObject();
            cleared.addProperty("events", events[0]);
            cleared.addProperty("entities", lastEntities[0]);
            cleared.addProperty("sheepDamaged", sheep2.getHealth() < health2Before);
            ctx.recordReturn("S24.explosion.clear_entities", cleared);
            active[0] = false;
            sheep2.discard();
            clearRegionEntities(level, box);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            if (sheep != null) {
                sheep.discard();
            }
            if (sheep2 != null) {
                sheep2.discard();
            }
        }
    }

    // -------------------------------------------------------------------------
    // S25: CropBlock#m_52272_ (getGrowthSpeed)
    //      (Task 23 crop group: Forge canSustainPlant / isFertile)
    // -------------------------------------------------------------------------
    private static void runS25CropGrowthSpeed(ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 101, 1400);
        BlockPos below = pos.below();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState dry = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 0);
        BlockState wet = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7);
        BlockState stone = Blocks.STONE.defaultBlockState();
        // Poppy is a BushBlock (IPlantable); Forge's canSustainPlant accepts dirt via BushBlock#mayPlaceOn
        // while vanilla's is(Blocks.FARMLAND) check does not.
        ctx.recordReturn("S25.crop.poppy_dirt", cropSpeedRecord(pos, below, dirt, dirt, Blocks.POPPY));
        ctx.recordReturn("S25.crop.wheat_dirt", cropSpeedRecord(pos, below, dirt, dirt, Blocks.WHEAT));
        ctx.recordReturn("S25.crop.farmland_dry", cropSpeedRecord(pos, below, dry, dry, Blocks.WHEAT));
        ctx.recordReturn("S25.crop.farmland_wet", cropSpeedRecord(pos, below, wet, wet, Blocks.WHEAT));
        ctx.recordReturn("S25.crop.stone", cropSpeedRecord(pos, below, stone, stone, Blocks.WHEAT));
    }

    private static JsonObject cropSpeedRecord(BlockPos pos, BlockPos below, BlockState center, BlockState surround, Block cropBlock) {
        float speed = CropAccess.growth(cropBlock, new FixedBlockGetter(below, center, surround), pos);
        JsonObject obj = new JsonObject();
        obj.addProperty("speed", NbtJson.f(speed));
        return obj;
    }

    private static final class CropAccess extends CropBlock {
        private CropAccess(BlockBehaviour.Properties properties) {
            super(properties);
        }

        static float growth(Block block, BlockGetter getter, BlockPos pos) {
            return getGrowthSpeed(block, getter, pos);
        }
    }

    private static final class FixedBlockGetter implements BlockGetter {
        private final BlockPos below;
        private final BlockState center;
        private final BlockState surround;

        private FixedBlockGetter(BlockPos below, BlockState center, BlockState surround) {
            this.below = below;
            this.center = center;
            this.surround = surround;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (pos.getY() == below.getY()) {
                return pos.equals(below) ? center : surround;
            }
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }

    // -------------------------------------------------------------------------
    // S26: LivingEntity#m_6668_ (dropAllDeathLoot)
    //      (Task 23 die group: Forge LootingLevelEvent, captureDrops, LivingDropsEvent)
    // -------------------------------------------------------------------------
    private static void runS26LivingDrops(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000026"), "VerifierPlayer26"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);

        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] lootingEvents = new int[1];
        final int[] lastOriginal = new int[1];
        final int[] dropEvents = new int[1];
        final int[] lastDropSize = new int[1];
        final int[] lastLootingLevel = new int[1];
        final boolean[] lastRecentlyHit = new boolean[1];
        Consumer<LootingLevelEvent> lootingListener = event -> {
            if (!active[0] || event.getEntity() == player) {
                return;
            }
            lootingEvents[0]++;
            lastOriginal[0] = event.getLootingLevel();
            if (mode[0] == 1) {
                event.setLootingLevel(2);
            }
        };
        Consumer<LivingDropsEvent> dropsListener = event -> {
            if (!active[0] || event.getEntity() == player) {
                return;
            }
            dropEvents[0]++;
            lastDropSize[0] = event.getDrops().size();
            lastLootingLevel[0] = event.getLootingLevel();
            lastRecentlyHit[0] = event.isRecentlyHit();
            if (mode[0] == 2) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(lootingListener);
        MinecraftForge.EVENT_BUS.addListener(dropsListener);
        try {
            // Case 1: observe
            clearRegionEntities(level, box);
            active[0] = true;
            mode[0] = 0;
            lootingEvents[0] = 0;
            lastOriginal[0] = -1;
            dropEvents[0] = 0;
            lastDropSize[0] = -1;
            lastLootingLevel[0] = -1;
            lastRecentlyHit[0] = false;
            Sheep sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(1400.5, 100.0, 1400.5);
            sheep.setNoAi(true);
            level.addFreshEntity(sheep);
            sheep.hurt(level.damageSources().playerAttack(player), 1000.0F);
            if (!sheep.isRemoved()) {
                sheep.discard();
            }
            ctx.recordReturn("S26.drops.observe", describeDrops(level, box, lootingEvents[0], lastOriginal[0],
                    dropEvents[0], lastDropSize[0], lastLootingLevel[0], lastRecentlyHit[0]));
            clearRegionEntities(level, box);

            // Case 2: LootingLevelEvent boosts looting level
            mode[0] = 1;
            lootingEvents[0] = 0;
            lastOriginal[0] = -1;
            dropEvents[0] = 0;
            lastDropSize[0] = -1;
            lastLootingLevel[0] = -1;
            lastRecentlyHit[0] = false;
            Sheep sheep2 = EntityType.SHEEP.create(level);
            if (sheep2 == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep2.setPos(1400.5, 100.0, 1400.5);
            sheep2.setNoAi(true);
            level.addFreshEntity(sheep2);
            sheep2.hurt(level.damageSources().playerAttack(player), 1000.0F);
            if (!sheep2.isRemoved()) {
                sheep2.discard();
            }
            ctx.recordReturn("S26.drops.looting_boost", describeDrops(level, box, lootingEvents[0], lastOriginal[0],
                    dropEvents[0], lastDropSize[0], lastLootingLevel[0], lastRecentlyHit[0]));
            clearRegionEntities(level, box);

            // Case 3: LivingDropsEvent canceled -> no drops spawned
            mode[0] = 2;
            lootingEvents[0] = 0;
            lastOriginal[0] = -1;
            dropEvents[0] = 0;
            lastDropSize[0] = -1;
            lastLootingLevel[0] = -1;
            lastRecentlyHit[0] = false;
            Sheep sheep3 = EntityType.SHEEP.create(level);
            if (sheep3 == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep3.setPos(1400.5, 100.0, 1400.5);
            sheep3.setNoAi(true);
            level.addFreshEntity(sheep3);
            sheep3.hurt(level.damageSources().playerAttack(player), 1000.0F);
            if (!sheep3.isRemoved()) {
                sheep3.discard();
            }
            ctx.recordReturn("S26.drops.cancel", describeDrops(level, box, lootingEvents[0], lastOriginal[0],
                    dropEvents[0], lastDropSize[0], lastLootingLevel[0], lastRecentlyHit[0]));
            active[0] = false;
            clearRegionEntities(level, box);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(lootingListener);
            MinecraftForge.EVENT_BUS.unregister(dropsListener);
            player.discard();
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject describeDrops(ServerLevel level, AABB box, int lootingEvents, int lastOriginal,
                                            int dropEvents, int lastDropSize, int lastLootingLevel, boolean lastRecentlyHit) {
        int itemEntities = 0;
        boolean wool = false;
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box)) {
            itemEntities++;
            if (item.getItem().is(Items.WHITE_WOOL)) {
                wool = true;
            }
        }
        JsonObject obj = new JsonObject();
        obj.addProperty("lootingEvents", lootingEvents);
        obj.addProperty("lastOriginal", lastOriginal);
        obj.addProperty("dropEvents", dropEvents);
        obj.addProperty("dropSize", lastDropSize);
        obj.addProperty("lootingLevel", lastLootingLevel);
        obj.addProperty("recentlyHit", lastRecentlyHit);
        obj.addProperty("itemEntities", itemEntities);
        obj.addProperty("wool", wool);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S27: LivingEntity#m_142535_ (causeFallDamage)
    //      (Task 23 living2 group: Forge LivingFallEvent)
    // -------------------------------------------------------------------------
    private static void runS27LivingFall(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final float[] lastDistance = new float[1];
        final float[] lastMultiplier = new float[1];
        Consumer<LivingFallEvent> listener = event -> {
            if (!active[0]) {
                return;
            }
            events[0]++;
            lastDistance[0] = event.getDistance();
            lastMultiplier[0] = event.getDamageMultiplier();
            if (mode[0] == 1) {
                event.setCanceled(true);
            } else if (mode[0] == 2) {
                event.setDistance(5.0F);
                event.setDamageMultiplier(2.0F);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            active[0] = true;
            // Case 1: observe only
            mode[0] = 0;
            events[0] = 0;
            lastDistance[0] = -1.0F;
            lastMultiplier[0] = -1.0F;
            ctx.recordReturn("S27.fall.observe", runFallCase(level, box, events, lastDistance, lastMultiplier));

            // Case 2: listener cancels
            mode[0] = 1;
            events[0] = 0;
            lastDistance[0] = -1.0F;
            lastMultiplier[0] = -1.0F;
            ctx.recordReturn("S27.fall.cancel", runFallCase(level, box, events, lastDistance, lastMultiplier));

            // Case 3: listener overrides distance and multiplier
            mode[0] = 2;
            events[0] = 0;
            lastDistance[0] = -1.0F;
            lastMultiplier[0] = -1.0F;
            ctx.recordReturn("S27.fall.modify", runFallCase(level, box, events, lastDistance, lastMultiplier));
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject runFallCase(ServerLevel level, AABB box, int[] events, float[] lastDistance, float[] lastMultiplier) {
        Sheep sheep = EntityType.SHEEP.create(level);
        if (sheep == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        sheep.setPos(1400.5, 100.0, 1400.5);
        sheep.setNoAi(true);
        level.addFreshEntity(sheep);
        float before = sheep.getHealth();
        boolean returned = sheep.causeFallDamage(10.0F, 1.0F, level.damageSources().fall());
        float after = sheep.getHealth();
        JsonObject obj = new JsonObject();
        obj.addProperty("events", events[0]);
        obj.addProperty("eventDistance", NbtJson.f(lastDistance[0]));
        obj.addProperty("eventMultiplier", NbtJson.f(lastMultiplier[0]));
        obj.addProperty("returned", returned);
        obj.addProperty("healthDelta", NbtJson.f(before - after));
        sheep.discard();
        clearRegionEntities(level, box);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S28: LivingEntity#m_147207_ (addEffect)
    //      (Task 23 living2 group: Forge MobEffectEvent.Added)
    // -------------------------------------------------------------------------
    private static void runS28MobEffectAdded(ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        final boolean[] active = new boolean[1];
        final int[] events = new int[1];
        final boolean[] lastOldPresent = new boolean[1];
        final int[] lastOldAmplifier = new int[1];
        final int[] lastNewAmplifier = new int[1];
        final boolean[] lastSourceNull = new boolean[1];
        Consumer<MobEffectEvent.Added> listener = event -> {
            if (!active[0]) {
                return;
            }
            events[0]++;
            MobEffectInstance old = event.getOldEffectInstance();
            lastOldPresent[0] = old != null;
            lastOldAmplifier[0] = old != null ? old.getAmplifier() : -1;
            lastNewAmplifier[0] = event.getEffectInstance().getAmplifier();
            lastSourceNull[0] = event.getEffectSource() == null;
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        Sheep sheep = null;
        try {
            active[0] = true;
            sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(1400.5, 100.0, 1400.5);
            sheep.setNoAi(true);
            level.addFreshEntity(sheep);

            // Case 1: first application
            events[0] = 0;
            lastOldPresent[0] = false;
            lastOldAmplifier[0] = -1;
            lastNewAmplifier[0] = -1;
            lastSourceNull[0] = false;
            boolean r1 = sheep.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 0), null);
            ctx.recordReturn("S28.effect.first", effectRecord(r1, events, lastOldPresent, lastOldAmplifier, lastNewAmplifier, lastSourceNull));

            // Case 2: upgrade with higher amplifier
            events[0] = 0;
            lastOldPresent[0] = false;
            lastOldAmplifier[0] = -1;
            lastNewAmplifier[0] = -1;
            lastSourceNull[0] = false;
            boolean r2 = sheep.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 400, 1), null);
            ctx.recordReturn("S28.effect.upgrade", effectRecord(r2, events, lastOldPresent, lastOldAmplifier, lastNewAmplifier, lastSourceNull));

            // Case 3: weaker application while stronger active
            events[0] = 0;
            lastOldPresent[0] = false;
            lastOldAmplifier[0] = -1;
            lastNewAmplifier[0] = -1;
            lastSourceNull[0] = false;
            boolean r3 = sheep.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100, 0), null);
            ctx.recordReturn("S28.effect.weaker", effectRecord(r3, events, lastOldPresent, lastOldAmplifier, lastNewAmplifier, lastSourceNull));
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            if (sheep != null) {
                sheep.discard();
            }
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject effectRecord(boolean result, int[] events, boolean[] lastOldPresent,
                                           int[] lastOldAmplifier, int[] lastNewAmplifier, boolean[] lastSourceNull) {
        JsonObject obj = new JsonObject();
        obj.addProperty("result", result);
        obj.addProperty("events", events[0]);
        obj.addProperty("oldPresent", lastOldPresent[0]);
        obj.addProperty("oldAmplifier", lastOldAmplifier[0]);
        obj.addProperty("newAmplifier", lastNewAmplifier[0]);
        obj.addProperty("sourceNull", lastSourceNull[0]);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S29: LivingEntity#m_8095_ (completeUsingItem)
    //      (Task 23 living2 group: Forge LivingEntityUseItemEvent.Finish)
    // -------------------------------------------------------------------------
    private static void runS29ItemUseFinish(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000029"), "VerifierPlayer29"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);

        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final int[] lastDuration = new int[1];
        final String[] lastResultItem = new String[1];
        final int[] lastResultCount = new int[1];
        final String[] lastEventItem = new String[1];
        Consumer<LivingEntityUseItemEvent.Finish> listener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            events[0]++;
            lastDuration[0] = event.getDuration();
            lastResultItem[0] = event.getResultStack().isEmpty() ? "EMPTY"
                    : BuiltInRegistries.ITEM.getKey(event.getResultStack().getItem()).toString();
            lastResultCount[0] = event.getResultStack().getCount();
            lastEventItem[0] = BuiltInRegistries.ITEM.getKey(event.getItem().getItem()).toString();
            if (mode[0] == 1) {
                event.setResultStack(new ItemStack(Items.EMERALD, 2));
            } else if (mode[0] == 2) {
                event.setResultStack(ItemStack.EMPTY);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            active[0] = true;
            // Case 1: observe
            mode[0] = 0;
            events[0] = 0;
            lastDuration[0] = -1;
            lastResultItem[0] = "NONE";
            lastResultCount[0] = -1;
            lastEventItem[0] = "NONE";
            startDrinking(player);
            player.handleEntityEvent((byte) 9);
            ctx.recordReturn("S29.use_finish.observe",
                    useFinishRecord(player, events, lastDuration, lastResultItem, lastResultCount, lastEventItem));

            // Case 2: listener replaces result with 2 emeralds
            mode[0] = 1;
            events[0] = 0;
            lastDuration[0] = -1;
            lastResultItem[0] = "NONE";
            lastResultCount[0] = -1;
            lastEventItem[0] = "NONE";
            startDrinking(player);
            player.handleEntityEvent((byte) 9);
            ctx.recordReturn("S29.use_finish.replace",
                    useFinishRecord(player, events, lastDuration, lastResultItem, lastResultCount, lastEventItem));

            // Case 3: listener empties result
            mode[0] = 2;
            events[0] = 0;
            lastDuration[0] = -1;
            lastResultItem[0] = "NONE";
            lastResultCount[0] = -1;
            lastEventItem[0] = "NONE";
            startDrinking(player);
            player.handleEntityEvent((byte) 9);
            ctx.recordReturn("S29.use_finish.empty",
                    useFinishRecord(player, events, lastDuration, lastResultItem, lastResultCount, lastEventItem));
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            player.discard();
            clearRegionEntities(level, box);
        }
    }

    private static void startDrinking(ServerPlayer player) {
        player.stopUsingItem();
        player.getInventory().clearContent();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.POTION));
        player.startUsingItem(InteractionHand.MAIN_HAND);
    }

    private static JsonObject useFinishRecord(ServerPlayer player, int[] events, int[] lastDuration,
                                              String[] lastResultItem, int[] lastResultCount, String[] lastEventItem) {
        ItemStack hand = player.getItemInHand(InteractionHand.MAIN_HAND);
        JsonObject obj = new JsonObject();
        obj.addProperty("events", events[0]);
        obj.addProperty("duration", lastDuration[0]);
        obj.addProperty("eventItem", lastEventItem[0]);
        obj.addProperty("resultItem", lastResultItem[0]);
        obj.addProperty("resultCount", lastResultCount[0]);
        obj.addProperty("handItem", hand.isEmpty() ? "EMPTY" : BuiltInRegistries.ITEM.getKey(hand.getItem()).toString());
        obj.addProperty("handCount", hand.getCount());
        return obj;
    }

    // -------------------------------------------------------------------------
    // S30: Player#m_6298_ (getProjectile)
    //      (Task 23 misc2 group: Forge LivingGetProjectileEvent)
    // -------------------------------------------------------------------------
    private static void runS30PlayerProjectile(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000030"), "VerifierPlayer30"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);

        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final String[] lastWeaponItem = new String[1];
        final String[] lastAmmoItem = new String[1];
        final int[] lastAmmoCount = new int[1];
        Consumer<LivingGetProjectileEvent> listener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            events[0]++;
            ItemStack weapon = event.getProjectileWeaponItemStack();
            lastWeaponItem[0] = weapon.isEmpty() ? "EMPTY" : BuiltInRegistries.ITEM.getKey(weapon.getItem()).toString();
            ItemStack ammo = event.getProjectileItemStack();
            lastAmmoItem[0] = ammo.isEmpty() ? "EMPTY" : BuiltInRegistries.ITEM.getKey(ammo.getItem()).toString();
            lastAmmoCount[0] = ammo.getCount();
            if (mode[0] == 1) {
                event.setProjectileItemStack(new ItemStack(Items.SPECTRAL_ARROW, 1));
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            active[0] = true;
            ItemStack bow = new ItemStack(Items.BOW);

            // Case 1: arrow in inventory, observe
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            mode[0] = 0;
            events[0] = 0;
            lastWeaponItem[0] = "NONE";
            lastAmmoItem[0] = "NONE";
            lastAmmoCount[0] = -1;
            ItemStack res1 = player.getProjectile(bow);
            ctx.recordReturn("S30.projectile.observe",
                    projectileRecord(res1, events, lastWeaponItem, lastAmmoItem, lastAmmoCount));

            // Case 2: no arrows
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            mode[0] = 0;
            events[0] = 0;
            lastWeaponItem[0] = "NONE";
            lastAmmoItem[0] = "NONE";
            lastAmmoCount[0] = -1;
            ItemStack res2 = player.getProjectile(bow);
            ctx.recordReturn("S30.projectile.empty",
                    projectileRecord(res2, events, lastWeaponItem, lastAmmoItem, lastAmmoCount));

            // Case 3: listener replaces projectile
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            mode[0] = 1;
            events[0] = 0;
            lastWeaponItem[0] = "NONE";
            lastAmmoItem[0] = "NONE";
            lastAmmoCount[0] = -1;
            ItemStack res3 = player.getProjectile(bow);
            ctx.recordReturn("S30.projectile.replace",
                    projectileRecord(res3, events, lastWeaponItem, lastAmmoItem, lastAmmoCount));

            // Case 4: creative fallback with no arrows
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getAbilities().instabuild = true;
            mode[0] = 0;
            events[0] = 0;
            lastWeaponItem[0] = "NONE";
            lastAmmoItem[0] = "NONE";
            lastAmmoCount[0] = -1;
            ItemStack res4 = player.getProjectile(bow);
            ctx.recordReturn("S30.projectile.creative",
                    projectileRecord(res4, events, lastWeaponItem, lastAmmoItem, lastAmmoCount));
            player.getAbilities().instabuild = false;
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
            player.discard();
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject projectileRecord(ItemStack result, int[] events, String[] lastWeaponItem,
                                               String[] lastAmmoItem, int[] lastAmmoCount) {
        JsonObject obj = new JsonObject();
        obj.addProperty("resultItem", result.isEmpty() ? "EMPTY" : BuiltInRegistries.ITEM.getKey(result.getItem()).toString());
        obj.addProperty("resultCount", result.getCount());
        obj.addProperty("events", events[0]);
        obj.addProperty("weaponItem", lastWeaponItem[0]);
        obj.addProperty("ammoItem", lastAmmoItem[0]);
        obj.addProperty("ammoCount", lastAmmoCount[0]);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S31: Level#m_255278_ (explode)
    //      (Task 23 misc2 group: Forge EntityMobGriefingEvent and ExplosionEvent.Start)
    // -------------------------------------------------------------------------
    private static void runS31LevelExplode(ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
        BlockPos centerBlock = new BlockPos(1400, 100, 1400);
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] startEvents = new int[1];
        final int[] griefEvents = new int[1];
        final boolean[] lastStartPresent = new boolean[1];
        Consumer<ExplosionEvent.Start> startListener = event -> {
            if (!active[0] || event.getLevel() != level) {
                return;
            }
            startEvents[0]++;
            lastStartPresent[0] = event.getExplosion() != null;
            if (mode[0] == 1) {
                event.setCanceled(true);
            }
        };
        Consumer<EntityMobGriefingEvent> griefListener = event -> {
            if (!active[0] || event.getEntity() != null && event.getEntity().getType() != EntityType.SHEEP) {
                return;
            }
            griefEvents[0]++;
            if (mode[0] == 2) {
                event.setResult(Event.Result.DENY);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(startListener);
        MinecraftForge.EVENT_BUS.addListener(griefListener);
        Sheep source = null;
        try {
            active[0] = true;
            source = EntityType.SHEEP.create(level);
            if (source == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            source.setPos(1402.5, 100.0, 1402.5);
            source.setNoAi(true);
            level.addFreshEntity(source);

            // Case 1: observe
            mode[0] = 0;
            startEvents[0] = 0;
            griefEvents[0] = 0;
            lastStartPresent[0] = false;
            ctx.recordReturn("S31.level_explode.observe", runLevelExplode(level, source, centerBlock, box,
                    startEvents, griefEvents, lastStartPresent));

            // Case 2: ExplosionEvent.Start canceled
            mode[0] = 1;
            startEvents[0] = 0;
            griefEvents[0] = 0;
            lastStartPresent[0] = false;
            ctx.recordReturn("S31.level_explode.start_cancel", runLevelExplode(level, source, centerBlock, box,
                    startEvents, griefEvents, lastStartPresent));

            // Case 3: EntityMobGriefingEvent denied
            mode[0] = 2;
            startEvents[0] = 0;
            griefEvents[0] = 0;
            lastStartPresent[0] = false;
            ctx.recordReturn("S31.level_explode.grief_deny", runLevelExplode(level, source, centerBlock, box,
                    startEvents, griefEvents, lastStartPresent));
            active[0] = false;
        } finally {
            MinecraftForge.EVENT_BUS.unregister(startListener);
            MinecraftForge.EVENT_BUS.unregister(griefListener);
            if (source != null) {
                source.discard();
            }
            level.setBlock(centerBlock, Blocks.AIR.defaultBlockState(), 3);
            clearRegionEntities(level, box);
        }
    }

    private static JsonObject runLevelExplode(ServerLevel level, Sheep source, BlockPos centerBlock, AABB box,
                                              int[] startEvents, int[] griefEvents, boolean[] lastStartPresent) {
        level.setBlock(centerBlock, Blocks.DIRT.defaultBlockState(), 3);
        Explosion explosion = level.explode(source, centerBlock.getX() + 0.5, centerBlock.getY(),
                centerBlock.getZ() + 0.5, 1.5F, false, Level.ExplosionInteraction.MOB);
        boolean dirtRemains = !level.getBlockState(centerBlock).isAir();
        JsonObject obj = new JsonObject();
        obj.addProperty("explosionPresent", explosion != null);
        obj.addProperty("startEvents", startEvents[0]);
        obj.addProperty("startExplosionPresent", lastStartPresent[0]);
        obj.addProperty("griefEvents", griefEvents[0]);
        obj.addProperty("dirtRemains", dirtRemains);
        level.setBlock(centerBlock, Blocks.AIR.defaultBlockState(), 3);
        clearRegionEntities(level, box);
        return obj;
    }

    // -------------------------------------------------------------------------
    // S32: DistanceManager#m_140784_ (addTicket) forced ticket registration
    //      (Task 23 distticket group: Forge forcedTickets map / shouldForceTicks)
    // -------------------------------------------------------------------------
    private static void runS32DistanceForcedTicket(ServerLevel level, ScenarioContext ctx) {
        DistanceManager dm = getDistanceManager(level);
        ChunkPos forcedPos = new ChunkPos(90, 90);
        ChunkPos plainPos = new ChunkPos(91, 91);
        ChunkPos removedPos = new ChunkPos(92, 92);
        JsonObject added = new JsonObject();
        added.addProperty("initialForced", dm.shouldForceTicks(forcedPos.toLong()));
        dm.addRegionTicket(TicketType.FORCED, forcedPos, 3, forcedPos, true);
        added.addProperty("afterAddForced", dm.shouldForceTicks(forcedPos.toLong()));
        dm.addRegionTicket(TicketType.FORCED, plainPos, 3, plainPos, false);
        added.addProperty("afterAddPlain", dm.shouldForceTicks(plainPos.toLong()));
        dm.addRegionTicket(TicketType.FORCED, removedPos, 3, removedPos, true);
        added.addProperty("afterAddRemoved", dm.shouldForceTicks(removedPos.toLong()));
        ctx.recordReturn("S32.distance.forced_ticket.add", added);
        JsonObject removed = new JsonObject();
        dm.removeRegionTicket(TicketType.FORCED, removedPos, 3, removedPos, true);
        removed.addProperty("afterRemoveForced", dm.shouldForceTicks(removedPos.toLong()));
        dm.removeRegionTicket(TicketType.FORCED, forcedPos, 3, forcedPos, true);
        removed.addProperty("afterRemoveForced2", dm.shouldForceTicks(forcedPos.toLong()));
        dm.removeRegionTicket(TicketType.FORCED, plainPos, 3, plainPos, false);
        removed.addProperty("afterRemovePlain", dm.shouldForceTicks(plainPos.toLong()));
        ctx.recordReturn("S32.distance.forced_ticket.remove", removed);
    }

    private static DistanceManager getDistanceManager(ServerLevel level) {
        Object source = level.getChunkSource();
        try {
            for (Field f : source.getClass().getDeclaredFields()) {
                if (f.getType() == DistanceManager.class) {
                    f.setAccessible(true);
                    return (DistanceManager) f.get(source);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read DistanceManager field", e);
        }
        throw new IllegalStateException("DistanceManager field not found in " + source.getClass().getName());
    }

    // -------------------------------------------------------------------------
    // S33: CatSpawner#m_35333_ (spawnCat)
    //      (Task 23 catspawn group: Forge moveTo order + MobSpawnEvent.FinalizeSpawn)
    // -------------------------------------------------------------------------
    private static void runS33CatSpawner(ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1395.0, 95.0, 1395.0, 1405.0, 110.0, 1405.0);
        BlockPos pos = new BlockPos(1400, 100, 1400);
        CatSpawner spawner = new CatSpawner();
        Method spawnCat = findMethodByParams(CatSpawner.class, int.class, BlockPos.class, ServerLevel.class);
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final double[] eventX = new double[1];
        final double[] eventY = new double[1];
        final double[] eventZ = new double[1];
        final String[] eventSpawnType = new String[1];
        final String[] eventEntity = new String[1];
        Consumer<MobSpawnEvent.FinalizeSpawn> listener = event -> {
            if (!active[0] || !(event.getEntity() instanceof Cat)) {
                return;
            }
            events[0]++;
            eventX[0] = event.getX();
            eventY[0] = event.getY();
            eventZ[0] = event.getZ();
            eventSpawnType[0] = event.getSpawnType().name();
            eventEntity[0] = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();
            if (mode[0] == 1) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            active[0] = true;
            clearEntitiesOfType(level, box, Cat.class);

            // Case 1: observe
            mode[0] = 0;
            events[0] = 0;
            eventX[0] = -1.0;
            eventY[0] = -1.0;
            eventZ[0] = -1.0;
            eventSpawnType[0] = null;
            eventEntity[0] = null;
            int ret1 = invokeSpawnCat(spawnCat, spawner, pos, level);
            ctx.recordReturn("S33.cat.observe", describeCatSpawn(level, box, ret1, events[0], eventX[0], eventY[0],
                    eventZ[0], eventSpawnType[0], eventEntity[0]));
            clearEntitiesOfType(level, box, Cat.class);

            // Case 2: FinalizeSpawn event cancelled
            mode[0] = 1;
            events[0] = 0;
            eventX[0] = -1.0;
            eventY[0] = -1.0;
            eventZ[0] = -1.0;
            eventSpawnType[0] = null;
            eventEntity[0] = null;
            int ret2 = invokeSpawnCat(spawnCat, spawner, pos, level);
            ctx.recordReturn("S33.cat.event_cancel", describeCatSpawn(level, box, ret2, events[0], eventX[0], eventY[0],
                    eventZ[0], eventSpawnType[0], eventEntity[0]));
            active[0] = false;
            clearEntitiesOfType(level, box, Cat.class);
        } finally {
            active[0] = false;
            MinecraftForge.EVENT_BUS.unregister(listener);
            clearEntitiesOfType(level, box, Cat.class);
        }
    }

    private static int invokeSpawnCat(Method spawnCat, CatSpawner spawner, BlockPos pos, ServerLevel level) {
        try {
            return (int) spawnCat.invoke(spawner, pos, level);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to invoke CatSpawner#spawnCat", e);
        }
    }

    private static JsonObject describeCatSpawn(ServerLevel level, AABB box, int returned, int events,
                                               double eventX, double eventY, double eventZ,
                                               String spawnType, String entity) {
        JsonObject obj = new JsonObject();
        obj.addProperty("returned", returned);
        obj.addProperty("events", events);
        obj.addProperty("eventX", eventX);
        obj.addProperty("eventY", eventY);
        obj.addProperty("eventZ", eventZ);
        obj.addProperty("eventSpawnType", spawnType == null ? "NONE" : spawnType);
        obj.addProperty("eventEntity", entity == null ? "NONE" : entity);
        List<Cat> cats = level.getEntitiesOfClass(Cat.class, box);
        obj.addProperty("cats", cats.size());
        if (!cats.isEmpty()) {
            Cat cat = cats.get(0);
            BlockPos cp = cat.blockPosition();
            obj.addProperty("catX", cp.getX());
            obj.addProperty("catY", cp.getY());
            obj.addProperty("catZ", cp.getZ());
            obj.addProperty("catAlive", cat.isAlive());
        } else {
            obj.addProperty("catX", -1);
            obj.addProperty("catY", -1);
            obj.addProperty("catZ", -1);
            obj.addProperty("catAlive", false);
        }
        return obj;
    }

    // -------------------------------------------------------------------------
    // S34: PhantomSpawner#m_7995_ (tick)
    //      (Task 23 phantom group: Forge PlayerSpawnPhantomsEvent and finalizeSpawn redirect)
    // -------------------------------------------------------------------------
    private static void runS34PhantomSpawner(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        AABB box = new AABB(1380.0, 100.0, 1380.0, 1420.0, 150.0, 1420.0);
        long savedDayTime = level.getDayTime();
        Difficulty savedDifficulty = level.getDifficulty();
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000034"), "VerifierPlayer34"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1400.5);
        player.getStats().setValue(player, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), Integer.MAX_VALUE);
        PhantomSpawner spawner = new PhantomSpawner();
        Field nextTickField = findFieldByType(PhantomSpawner.class, int.class);
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] phantomEvents = new int[1];
        final int[] finalizeEvents = new int[1];
        final int[] joinEvents = new int[1];
        final String[] finalizeEntity = new String[1];
        final String[] finalizeSpawnType = new String[1];
        Consumer<PlayerSpawnPhantomsEvent> phantomListener = event -> {
            if (!active[0] || event.getEntity() != player) {
                return;
            }
            phantomEvents[0]++;
            if (mode[0] == 0) {
                event.setResult(Event.Result.ALLOW);
                event.setPhantomsToSpawn(2);
            } else {
                event.setResult(Event.Result.DENY);
            }
        };
        Consumer<MobSpawnEvent.FinalizeSpawn> finalizeListener = event -> {
            if (!active[0] || !(event.getEntity() instanceof Phantom)) {
                return;
            }
            finalizeEvents[0]++;
            finalizeEntity[0] = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();
            finalizeSpawnType[0] = event.getSpawnType().name();
        };
        Consumer<EntityJoinLevelEvent> joinListener = event -> {
            if (active[0] && event.getEntity() instanceof Phantom) {
                joinEvents[0]++;
            }
        };
        MinecraftForge.EVENT_BUS.addListener(phantomListener);
        MinecraftForge.EVENT_BUS.addListener(finalizeListener);
        MinecraftForge.EVENT_BUS.addListener(joinListener);
        try {
            server.setDifficulty(Difficulty.HARD, true);
            level.setDayTime(18000L);
            level.updateSkyBrightness();
            level.getChunk(87, 87).setInhabitedTime(3600000L);
            for (int cx = 85; cx <= 89; ++cx) {
                for (int cz = 85; cz <= 89; ++cz) {
                    level.getChunk(cx, cz);
                }
            }
            clearEntitiesOfType(level, box, Phantom.class);
            level.players().add(player);
            active[0] = true;

            // Case 1: ALLOW with phantomsToSpawn=2
            mode[0] = 0;
            phantomEvents[0] = 0;
            finalizeEvents[0] = 0;
            joinEvents[0] = 0;
            finalizeEntity[0] = null;
            finalizeSpawnType[0] = null;
            setIntField(nextTickField, spawner, 0);
            level.getRandom().setSeed(0x5A17L);
            int retAllow = spawner.tick(level, true, true);
            ctx.recordReturn("S34.phantom.allow", describePhantom(retAllow, phantomEvents[0],
                    finalizeEvents[0], joinEvents[0], finalizeEntity[0], finalizeSpawnType[0]));
            clearEntitiesOfType(level, box, Phantom.class);

            // Case 2: DENY
            mode[0] = 1;
            phantomEvents[0] = 0;
            finalizeEvents[0] = 0;
            joinEvents[0] = 0;
            finalizeEntity[0] = null;
            finalizeSpawnType[0] = null;
            setIntField(nextTickField, spawner, 0);
            level.getRandom().setSeed(0x5A17L);
            int retDeny = spawner.tick(level, true, true);
            ctx.recordReturn("S34.phantom.deny", describePhantom(retDeny, phantomEvents[0],
                    finalizeEvents[0], joinEvents[0], finalizeEntity[0], finalizeSpawnType[0]));
            active[0] = false;
            clearEntitiesOfType(level, box, Phantom.class);
        } finally {
            active[0] = false;
            MinecraftForge.EVENT_BUS.unregister(phantomListener);
            MinecraftForge.EVENT_BUS.unregister(finalizeListener);
            MinecraftForge.EVENT_BUS.unregister(joinListener);
            level.players().remove(player);
            player.discard();
            clearEntitiesOfType(level, box, Phantom.class);
            level.setDayTime(savedDayTime);
            level.updateSkyBrightness();
            server.setDifficulty(savedDifficulty, true);
        }
    }

    private static JsonObject describePhantom(int returned, int phantomEvents, int finalizeEvents,
                                               int joinEvents, String entity, String spawnType) {
        JsonObject obj = new JsonObject();
        obj.addProperty("returned", returned);
        obj.addProperty("phantomEvents", phantomEvents);
        obj.addProperty("finalizeEvents", finalizeEvents);
        obj.addProperty("joinEvents", joinEvents);
        obj.addProperty("finalizeEntity", entity == null ? "NONE" : entity);
        obj.addProperty("finalizeSpawnType", spawnType == null ? "NONE" : spawnType);
        return obj;
    }

    private static void clearEntitiesOfType(ServerLevel level, AABB box, Class<? extends Entity> type) {
        for (Entity e : level.getEntitiesOfClass(type, box)) {
            e.discard();
        }
    }

    private static Method findMethodByParams(Class<?> cls, Class<?> returnType, Class<?>... params) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getReturnType() != returnType) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length != params.length) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < p.length; i++) {
                if (p[i] != params[i]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("Method not found on " + cls.getName());
    }

    private static Field findFieldByType(Class<?> cls, Class<?> type) {
        for (Field f : cls.getDeclaredFields()) {
            if (f.getType() == type) {
                f.setAccessible(true);
                return f;
            }
        }
        throw new IllegalStateException("Field of type " + type.getName() + " not found on " + cls.getName());
    }

    private static void setIntField(Field field, Object target, int value) {
        try {
            field.setInt(target, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to set int field " + field.getName(), e);
        }
    }

    // -------------------------------------------------------------------------
    // S35: StartAttacking#m_257271_ (lambda$create$1)
    //      (Task 23 startattack group: Forge LivingChangeTargetEvent BEHAVIOR_TARGET)
    // -------------------------------------------------------------------------
    private static void runS35StartAttacking(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        Mob zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("failed to create zombie");
        }
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000035"), "VerifierPlayer35"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(1400.5, 100.0, 1402.5);
        ServerPlayer other = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000036"), "VerifierPlayer36"));
        RecordingPacketListener.attach(server, other, ctx, false);
        other.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        other.setPos(1400.5, 100.0, 1403.5);
        Method lambda = findMethodByParams(StartAttacking.class, boolean.class, Predicate.class, Function.class,
                MemoryAccessor.class, MemoryAccessor.class, ServerLevel.class, Mob.class, long.class);
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final boolean[] eventEntityOk = new boolean[1];
        final boolean[] eventOriginalOk = new boolean[1];
        final String[] eventType = new String[1];
        final boolean[] eventNewTargetIsPlayer = new boolean[1];
        Consumer<LivingChangeTargetEvent> listener = event -> {
            if (!active[0] || event.getEntity() != zombie) {
                return;
            }
            events[0]++;
            eventEntityOk[0] = event.getEntity() == zombie;
            eventOriginalOk[0] = event.getOriginalTarget() == player;
            eventType[0] = String.valueOf(event.getTargetType());
            eventNewTargetIsPlayer[0] = event.getNewTarget() == player;
            if (mode[0] == 1) {
                event.setCanceled(true);
            } else if (mode[0] == 2) {
                event.setNewTarget(other);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(listener);
        Difficulty savedDifficulty = level.getDifficulty();
        try {
            server.setDifficulty(Difficulty.HARD, true);
            zombie.setPos(1400.5, 100.0, 1400.5);
            zombie.setNoAi(true);
            level.addFreshEntity(zombie);
            Brain<LivingEntity> brain = new Brain<>(List.of(MemoryModuleType.ATTACK_TARGET, MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE), List.of(), ImmutableList.of(), () -> null);
            MemoryAccessor attack = new MemoryAccessor(brain, MemoryModuleType.ATTACK_TARGET, null);
            MemoryAccessor cantReach = new MemoryAccessor(brain, MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, null);
            active[0] = true;

            // Case 1: observe
            mode[0] = 0;
            resetStartAttackingCase(brain, events, eventEntityOk, eventOriginalOk, eventType, eventNewTargetIsPlayer);
            boolean ret1 = invokeStartAttackingLambda(lambda, zombie, player, attack, cantReach, level);
            ctx.recordReturn("S35.start_attacking.observe", describeStartAttacking(ret1, brain, events[0],
                    eventEntityOk[0], eventOriginalOk[0], eventType[0], eventNewTargetIsPlayer[0], player));

            // Case 2: cancel event
            mode[0] = 1;
            resetStartAttackingCase(brain, events, eventEntityOk, eventOriginalOk, eventType, eventNewTargetIsPlayer);
            boolean ret2 = invokeStartAttackingLambda(lambda, zombie, player, attack, cantReach, level);
            ctx.recordReturn("S35.start_attacking.cancel", describeStartAttacking(ret2, brain, events[0],
                    eventEntityOk[0], eventOriginalOk[0], eventType[0], eventNewTargetIsPlayer[0], null));

            // Case 3: replace target
            mode[0] = 2;
            resetStartAttackingCase(brain, events, eventEntityOk, eventOriginalOk, eventType, eventNewTargetIsPlayer);
            boolean ret3 = invokeStartAttackingLambda(lambda, zombie, player, attack, cantReach, level);
            ctx.recordReturn("S35.start_attacking.replace", describeStartAttacking(ret3, brain, events[0],
                    eventEntityOk[0], eventOriginalOk[0], eventType[0], eventNewTargetIsPlayer[0], other));
            active[0] = false;
        } finally {
            active[0] = false;
            MinecraftForge.EVENT_BUS.unregister(listener);
            zombie.discard();
            player.discard();
            other.discard();
            server.setDifficulty(savedDifficulty, true);
        }
    }

    private static void resetStartAttackingCase(Brain<LivingEntity> brain, int[] events, boolean[] eventEntityOk,
                                                boolean[] eventOriginalOk, String[] eventType,
                                                boolean[] eventNewTargetIsPlayer) {
        events[0] = 0;
        eventEntityOk[0] = false;
        eventOriginalOk[0] = false;
        eventType[0] = null;
        eventNewTargetIsPlayer[0] = false;
        brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
        brain.setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, Optional.of(123L));
    }

    private static boolean invokeStartAttackingLambda(Method lambda, Mob mob, LivingEntity target,
                                                      MemoryAccessor attack, MemoryAccessor cantReach,
                                                      ServerLevel level) {
        try {
            Predicate<Mob> predicate = m -> true;
            Function<Mob, Optional<? extends LivingEntity>> function = m -> Optional.of(target);
            return (boolean) lambda.invoke(null, predicate, function, attack, cantReach, level, mob, 0L);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to invoke StartAttacking lambda", e);
        }
    }

    private static JsonObject describeStartAttacking(boolean returned, Brain<LivingEntity> brain, int events,
                                                     boolean eventEntityOk, boolean eventOriginalOk,
                                                     String eventType, boolean eventNewTargetIsPlayer,
                                                     LivingEntity expectedTarget) {
        JsonObject obj = new JsonObject();
        obj.addProperty("returned", returned);
        obj.addProperty("events", events);
        obj.addProperty("eventEntityOk", eventEntityOk);
        obj.addProperty("eventOriginalOk", eventOriginalOk);
        obj.addProperty("eventType", eventType == null ? "NONE" : eventType);
        obj.addProperty("eventNewTargetIsPlayer", eventNewTargetIsPlayer);
        Optional<LivingEntity> memory = brain.getMemory(MemoryModuleType.ATTACK_TARGET);
        obj.addProperty("targetPresent", memory.isPresent());
        obj.addProperty("targetIsExpected", expectedTarget != null && memory.isPresent() && memory.get() == expectedTarget);
        obj.addProperty("cantReachPresent", brain.getMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isPresent());
        return obj;
    }

    // -------------------------------------------------------------------------
    // S36: ChunkMap#m_140258_ (save)
    //      (Task 23 chunkmap group: Forge ChunkDataEvent.Save)
    // -------------------------------------------------------------------------
    private static void runS36ChunkSaveEvent(ServerLevel level, ScenarioContext ctx) {
        ChunkPos cp = new ChunkPos(87, 87);
        LevelChunk chunk = level.getChunk(87, 87);
        ChunkSaveListener listener = new ChunkSaveListener(chunk, cp);
        MinecraftForge.EVENT_BUS.addListener(listener);
        try {
            listener.active = true;
            chunk.setUnsaved(true);
            Object source = level.getChunkSource();
            Field chunkMapField = findFieldByType(source.getClass(), ChunkMap.class);
            ChunkMap chunkMap = (ChunkMap) getFieldValue(chunkMapField, source);
            Method save = findChunkMapSave();
            boolean saved = (boolean) save.invoke(chunkMap, chunk);
            JsonObject out = new JsonObject();
            out.addProperty("saved", saved);
            out.addProperty("events", listener.events);
            out.addProperty("chunkX", listener.lastX);
            out.addProperty("chunkZ", listener.lastZ);
            out.addProperty("dimension", listener.lastDim == null ? "NONE" : listener.lastDim);
            out.addProperty("dataNonNull", listener.lastDataNonNull);
            out.addProperty("chunkMatches", listener.lastChunkMatches);
            ctx.recordReturn("S36.chunk.save_event", out);
            chunk.setUnsaved(true);
            boolean saved2 = (boolean) save.invoke(chunkMap, chunk);
            JsonObject out2 = new JsonObject();
            out2.addProperty("saved", saved2);
            out2.addProperty("events", listener.events);
            out2.addProperty("chunkX", listener.lastX);
            out2.addProperty("chunkZ", listener.lastZ);
            out2.addProperty("dimension", listener.lastDim == null ? "NONE" : listener.lastDim);
            out2.addProperty("dataNonNull", listener.lastDataNonNull);
            out2.addProperty("chunkMatches", listener.lastChunkMatches);
            ctx.recordReturn("S36.chunk.save_event_second", out2);
            listener.active = false;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to invoke ChunkMap#save", e);
        } finally {
            listener.active = false;
            MinecraftForge.EVENT_BUS.unregister(listener);
            if (chunk.isUnsaved()) {
                chunk.setUnsaved(false);
            }
        }
    }

    private static Method findChunkMapSave() {
        for (Method m : ChunkMap.class.getDeclaredMethods()) {
            if (m.isSynthetic() || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 1 && p[0] == ChunkAccess.class && m.getReturnType() == boolean.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("ChunkMap.save(ChunkAccess) not found");
    }

    private static final class ChunkSaveListener implements Consumer<ChunkDataEvent.Save> {
        private final LevelChunk chunk;
        private final ChunkPos expected;
        private boolean active;
        private int events;
        private int lastX;
        private int lastZ;
        private String lastDim;
        private boolean lastDataNonNull;
        private boolean lastChunkMatches;

        private ChunkSaveListener(LevelChunk chunk, ChunkPos expected) {
            this.chunk = chunk;
            this.expected = expected;
        }

        @Override
        public void accept(ChunkDataEvent.Save event) {
            if (!active || event.getChunk() == null) {
                return;
            }
            ChunkPos pos = event.getChunk().getPos();
            if (pos.x != expected.x || pos.z != expected.z) {
                return;
            }
            events++;
            lastX = pos.x;
            lastZ = pos.z;
            lastDim = event.getLevel() instanceof Level lvl ? lvl.dimension().location().toString() : "UNKNOWN";
            lastDataNonNull = event.getData() != null;
            lastChunkMatches = event.getChunk() == chunk;
            if (event.getData() != null) {
                event.getData().putBoolean("artynis_marker", true);
            }
        }
    }

    // -------------------------------------------------------------------------
    // S37: PlayerList#m_11261_ (placeNewPlayer)
    //      (Task 23 playerlist group: Forge address string, registry sync, datapack sync, login event)
    // -------------------------------------------------------------------------
    private static void runS37PlayerLogin(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        final ServerPlayer[] created = new ServerPlayer[1];
        final int[] datapackSync = new int[1];
        final boolean[] datapackPlayer = new boolean[1];
        final boolean[] datapackList = new boolean[1];
        final int[] loggedIn = new int[1];
        final boolean[] loggedInPlayer = new boolean[1];
        Consumer<OnDatapackSyncEvent> syncListener = event -> {
            if (created[0] == null || event.getPlayer() != created[0]) {
                return;
            }
            datapackSync[0]++;
            datapackPlayer[0] = event.getPlayer() == created[0];
            datapackList[0] = event.getPlayerList() == server.getPlayerList();
        };
        Consumer<PlayerEvent.PlayerLoggedInEvent> loginListener = event -> {
            if (created[0] == null || event.getEntity() != created[0]) {
                return;
            }
            loggedIn[0]++;
            loggedInPlayer[0] = event.getEntity() == created[0];
        };
        MinecraftForge.EVENT_BUS.addListener(syncListener);
        MinecraftForge.EVENT_BUS.addListener(loginListener);
        ServerPlayer player = null;
        try {
            player = new ServerPlayer(server, level, new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000037"), "VerifierPlayer37"));
            created[0] = player;
            player.setPos(1400.5, 100.0, 1400.5);
            RecordingPacketListener.RecordingConnection conn = new RecordingPacketListener.RecordingConnection(ctx, false);
            attachEmbeddedChannel(conn);
            server.getPlayerList().placeNewPlayer(conn, player);
            JsonObject out = new JsonObject();
            out.addProperty("datapackSyncEvents", datapackSync[0]);
            out.addProperty("datapackPlayerMatches", datapackPlayer[0]);
            out.addProperty("datapackListMatches", datapackList[0]);
            out.addProperty("loggedInEvents", loggedIn[0]);
            out.addProperty("loggedInPlayerMatches", loggedInPlayer[0]);
            out.addProperty("playerListed", server.getPlayerList().getPlayers().contains(player));
            ctx.recordReturn("S37.player_login", out);
        } finally {
            created[0] = null;
            MinecraftForge.EVENT_BUS.unregister(syncListener);
            MinecraftForge.EVENT_BUS.unregister(loginListener);
            if (player != null && server.getPlayerList().getPlayers().contains(player)) {
                server.getPlayerList().remove(player);
            }
        }
    }

    private static void attachEmbeddedChannel(Connection connection) {
        Field channelField = findFieldByType(Connection.class, Channel.class);
        try {
            channelField.set(connection, new EmbeddedChannel());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to set Connection channel", e);
        }
    }

    // -------------------------------------------------------------------------
    // S38: LivingEntity#m_6075_ (baseTick)
    //      (Task 23 breathe group: Forge LivingBreatheEvent / LivingDrownEvent)
    // -------------------------------------------------------------------------
    private static final class BreatheCapture {
        int breatheEvents;
        int drownEvents;
        boolean canBreathe;
        boolean canRefill;
        int consume;
        int refill;
        boolean drowning;
        float damage;
        int bubbles;
        boolean canceled;

        void reset() {
            breatheEvents = 0;
            drownEvents = 0;
            canBreathe = false;
            canRefill = false;
            consume = 0;
            refill = 0;
            drowning = false;
            damage = 0.0F;
            bubbles = 0;
            canceled = false;
        }

        JsonObject describe(Pig pig) {
            JsonObject obj = new JsonObject();
            obj.addProperty("air", pig.getAirSupply());
            obj.addProperty("health", pig.getHealth());
            obj.addProperty("breatheEvents", breatheEvents);
            obj.addProperty("drownEvents", drownEvents);
            obj.addProperty("canBreathe", canBreathe);
            obj.addProperty("canRefill", canRefill);
            obj.addProperty("consume", consume);
            obj.addProperty("refill", refill);
            obj.addProperty("drowning", drowning);
            obj.addProperty("damage", damage);
            obj.addProperty("bubbles", bubbles);
            obj.addProperty("canceled", canceled);
            return obj;
        }
    }

    private static void runS38LivingBreathe(ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 100, 1400);
        final LivingEntity[] current = new LivingEntity[1];
        final int[] mode = new int[1];
        final BreatheCapture cap = new BreatheCapture();
        Consumer<LivingBreatheEvent> breatheListener = event -> {
            if (current[0] == null || event.getEntity() != current[0]) {
                return;
            }
            cap.breatheEvents++;
            if (mode[0] == 1) {
                event.setRefillAirAmount(7);
            } else if (mode[0] == 2) {
                event.setCanRefillAir(false);
            } else if (mode[0] == 3) {
                event.setCanBreathe(false);
                event.setConsumeAirAmount(3);
            }
            cap.canBreathe = event.canBreathe();
            cap.canRefill = event.canRefillAir();
            cap.consume = event.getConsumeAirAmount();
            cap.refill = event.getRefillAirAmount();
        };
        Consumer<LivingDrownEvent> drownListener = event -> {
            if (current[0] == null || event.getEntity() != current[0]) {
                return;
            }
            cap.drownEvents++;
            if (mode[0] == 4) {
                event.setCanceled(true);
            } else if (mode[0] == 5) {
                event.setDamageAmount(1.5F);
                event.setBubbleCount(3);
            }
            cap.drowning = event.isDrowning();
            cap.damage = event.getDamageAmount();
            cap.bubbles = event.getBubbleCount();
            cap.canceled = event.isCanceled();
        };
        MinecraftForge.EVENT_BUS.addListener(breatheListener);
        MinecraftForge.EVENT_BUS.addListener(drownListener);
        List<Pig> pigs = new ArrayList<>();
        List<Boat> boats = new ArrayList<>();
        try {
            // Case 1: observe underwater drowning
            level.setBlock(pos, Blocks.WATER.defaultBlockState(), 2);
            Pig pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(-19);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 0;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.observe", cap.describe(pig));

            // Case 2: modify refill amount out of water
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(100);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 1;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.refill_modify", cap.describe(pig));

            // Case 3: canRefillAir false out of water
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(100);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 2;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.no_refill", cap.describe(pig));

            // Case 4: modify consume amount underwater
            level.setBlock(pos, Blocks.WATER.defaultBlockState(), 2);
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(50);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 3;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.consume_modify", cap.describe(pig));

            // Case 5: cancel drown event
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(-19);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 4;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.drown_cancel", cap.describe(pig));

            // Case 6: modify drown damage and bubble count
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.setAirSupply(-19);
            pig.setHealth(10.0F);
            current[0] = pig;
            mode[0] = 5;
            cap.reset();
            pig.baseTick();
            ctx.recordReturn("S38.breathe.drown_modify", cap.describe(pig));

            // Case 7: Forge fluid type with canFluidExtinguish=true clears fire without water/rain/bubble.
            // Pig rides a boat so Entity#updateInWaterStateAndDoFluidPushing skips its generic custom-fluid
            // extinguish block; only LivingEntity#baseTick's isInFluidType(canFluidExtinguish) term remains.
            level.setBlock(pos, TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState(), 2);
            Boat extinguishBoat = EntityType.BOAT.create(level);
            if (extinguishBoat == null) {
                throw new IllegalStateException("failed to create boat");
            }
            extinguishBoat.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            level.addFreshEntity(extinguishBoat);
            boats.add(extinguishBoat);
            pig = createBreathePig(level, pos);
            pigs.add(pig);
            pig.startRiding(extinguishBoat, true);
            pig.setAirSupply(300);
            pig.setHealth(10.0F);
            pig.setRemainingFireTicks(100);
            pig.updateFluidHeightAndDoFluidPushing(state ->
                    state.getFluidType() == TestMod.TEST_EXTINGUISH_FLUID_TYPE.get());
            int fireBefore = pig.getRemainingFireTicks();
            boolean inExtinguishTypeBefore = pig.isInFluidType(TestMod.TEST_EXTINGUISH_FLUID_TYPE.get());
            current[0] = pig;
            mode[0] = 0;
            cap.reset();
            pig.baseTick();
            JsonObject extinguish = new JsonObject();
            extinguish.addProperty("inFluidTypeBefore", inExtinguishTypeBefore);
            extinguish.addProperty("fireBefore", fireBefore);
            extinguish.addProperty("fireAfter", pig.getRemainingFireTicks());
            ctx.recordReturn("S38.breathe.extinguish_fluid", extinguish);
        } finally {
            current[0] = null;
            MinecraftForge.EVENT_BUS.unregister(breatheListener);
            MinecraftForge.EVENT_BUS.unregister(drownListener);
            for (Pig p : pigs) {
                p.discard();
            }
            for (Boat b : boats) {
                b.discard();
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static Pig createBreathePig(ServerLevel level, BlockPos pos) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("failed to create pig");
        }
        pig.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        pig.setNoAi(true);
        return pig;
    }

    // -------------------------------------------------------------------------
    // S39: RangedBowAttackGoal (Task 23 rangedbow group: BowItem predicate)
    // -------------------------------------------------------------------------
    private static void runS39RangedBow(ServerLevel level, ScenarioContext ctx) {
        Skeleton skeleton = EntityType.SKELETON.create(level);
        Pig target = EntityType.PIG.create(level);
        if (skeleton == null || target == null) {
            throw new IllegalStateException("failed to create skeleton/pig");
        }
        skeleton.setPos(1400.5, 100.0, 1400.5);
        target.setPos(1403.5, 100.0, 1400.5);
        skeleton.setNoAi(true);
        target.setNoAi(true);
        level.addFreshEntity(skeleton);
        level.addFreshEntity(target);
        try {
            skeleton.setTarget(target);
            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestMod.TEST_BOW.get()));
            RangedBowAttackGoal<Skeleton> customGoal = new RangedBowAttackGoal<>(skeleton, 1.0D, 20, 15.0F);
            JsonObject custom = new JsonObject();
            custom.addProperty("canUse", customGoal.canUse());
            ctx.recordReturn("S39.rangedbow.custom_bow_can_use", custom);

            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            RangedBowAttackGoal<Skeleton> vanillaGoal = new RangedBowAttackGoal<>(skeleton, 1.0D, 20, 15.0F);
            JsonObject vanilla = new JsonObject();
            vanilla.addProperty("canUse", vanillaGoal.canUse());
            ctx.recordReturn("S39.rangedbow.vanilla_bow_can_use", vanilla);

            skeleton.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            RangedBowAttackGoal<Skeleton> noneGoal = new RangedBowAttackGoal<>(skeleton, 1.0D, 20, 15.0F);
            JsonObject none = new JsonObject();
            none.addProperty("canUse", noneGoal.canUse());
            ctx.recordReturn("S39.rangedbow.no_bow_can_use", none);

            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestMod.TEST_BOW.get()));
            skeleton.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.BOW));
            skeleton.stopUsingItem();
            RangedBowAttackGoal<Skeleton> tickGoal = new RangedBowAttackGoal<>(skeleton, 1.0D, 20, 15.0F);
            tickGoal.tick();
            JsonObject hand = new JsonObject();
            hand.addProperty("usedHand", String.valueOf(skeleton.getUsedItemHand()));
            ctx.recordReturn("S39.rangedbow.tick_hand", hand);
        } finally {
            skeleton.discard();
            target.discard();
        }
    }

    // -------------------------------------------------------------------------
    // S40: Entity#m_204031_ (updateFluidHeightAndDoFluidPushing)
    //      (Task 23 entityfluid group: Forge per-fluid-type height tracking)
    // -------------------------------------------------------------------------
    private static void runS40EntityFluid(ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 100, 1400);
        Pig waterPig = null;
        Pig lavaPig = null;
        Pig airPig = null;
        try {
            level.setBlock(pos, Blocks.WATER.defaultBlockState(), 2);
            waterPig = createBreathePig(level, pos);
            boolean waterRet = waterPig.updateFluidHeightAndDoFluidPushing(FluidTags.WATER, 0.014D);
            JsonObject water = new JsonObject();
            water.addProperty("returned", waterRet);
            water.addProperty("waterTypeHeight", waterPig.getFluidTypeHeight(ForgeMod.WATER_TYPE.get()));
            water.addProperty("lavaTypeHeight", waterPig.getFluidTypeHeight(ForgeMod.LAVA_TYPE.get()));
            water.addProperty("inWaterType", waterPig.isInFluidType(ForgeMod.WATER_TYPE.get()));
            water.addProperty("waterTagHeight", waterPig.getFluidHeight(FluidTags.WATER));
            ctx.recordReturn("S40.entity_fluid.water", water);

            level.setBlock(pos, Blocks.LAVA.defaultBlockState(), 2);
            lavaPig = createBreathePig(level, pos);
            boolean lavaRet = lavaPig.updateFluidHeightAndDoFluidPushing(FluidTags.LAVA, 0.0023333333333333335D);
            JsonObject lava = new JsonObject();
            lava.addProperty("returned", lavaRet);
            lava.addProperty("waterTypeHeight", lavaPig.getFluidTypeHeight(ForgeMod.WATER_TYPE.get()));
            lava.addProperty("lavaTypeHeight", lavaPig.getFluidTypeHeight(ForgeMod.LAVA_TYPE.get()));
            lava.addProperty("inLavaType", lavaPig.isInFluidType(ForgeMod.LAVA_TYPE.get()));
            lava.addProperty("lavaTagHeight", lavaPig.getFluidHeight(FluidTags.LAVA));
            ctx.recordReturn("S40.entity_fluid.lava", lava);

            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            airPig = createBreathePig(level, pos);
            boolean airRet = airPig.updateFluidHeightAndDoFluidPushing(FluidTags.WATER, 0.014D);
            JsonObject air = new JsonObject();
            air.addProperty("returned", airRet);
            air.addProperty("waterTypeHeight", airPig.getFluidTypeHeight(ForgeMod.WATER_TYPE.get()));
            air.addProperty("inWaterType", airPig.isInFluidType(ForgeMod.WATER_TYPE.get()));
            air.addProperty("waterTagHeight", airPig.getFluidHeight(FluidTags.WATER));
            ctx.recordReturn("S40.entity_fluid.air", air);
        } finally {
            if (waterPig != null) {
                waterPig.discard();
            }
            if (lavaPig != null) {
                lavaPig.discard();
            }
            if (airPig != null) {
                airPig.discard();
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    // -------------------------------------------------------------------------
    // S41: ChestBlockEntity#m_155250_ (setBlockState)
    //      (Task 23 chest group: Forge chest capability invalidation on setBlockState)
    // -------------------------------------------------------------------------
    private static void runS41ChestSetState(ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 100, 1400);
        level.setBlock(pos, Blocks.CHEST.defaultBlockState(), 2);
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof ChestBlockEntity chest)) {
            throw new IllegalStateException("ChestBlockEntity not found at " + pos);
        }
        try {
            LazyOptional<?> opt1 = chest.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            boolean present1 = opt1.isPresent();
            Object handler1 = opt1.orElse(null);
            BlockState newState = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.EAST);
            chest.setBlockState(newState);
            boolean presentAfter = opt1.isPresent();
            LazyOptional<?> opt2 = chest.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            boolean present2 = opt2.isPresent();
            boolean handlerChanged = opt2.orElse(null) != handler1;
            JsonObject out = new JsonObject();
            out.addProperty("presentBefore", present1);
            out.addProperty("presentAfterInvalidate", presentAfter);
            out.addProperty("presentNew", present2);
            out.addProperty("handlerChanged", handlerChanged);
            ctx.recordReturn("S41.chest.set_state", out);

            Object handler2 = opt2.orElse(null);
            BlockState newState2 = newState.setValue(ChestBlock.FACING, Direction.SOUTH);
            chest.setBlockState(newState2);
            boolean presentAfter2 = opt2.isPresent();
            LazyOptional<?> opt3 = chest.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            JsonObject out2 = new JsonObject();
            out2.addProperty("presentAfterInvalidate", presentAfter2);
            out2.addProperty("presentNew", opt3.isPresent());
            out2.addProperty("handlerChanged", opt3.orElse(null) != handler2);
            ctx.recordReturn("S41.chest.set_state_second", out2);
        } finally {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    // -------------------------------------------------------------------------
    // S42: PotionBrewing#m_43502_/m_43511_/m_43513_/m_43519_/m_43524_/m_43529_
    //      (Task 23 potion group: Forge Holder-based PotionBrewing.Mix fields)
    // -------------------------------------------------------------------------
    private static void runS42PotionBrewing(ScenarioContext ctx) {
        ItemStack water = PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.WATER);
        ItemStack awkward = PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.AWKWARD);
        ItemStack netherWart = new ItemStack(Items.NETHER_WART);
        ItemStack gunpowder = new ItemStack(Items.GUNPOWDER);
        try {
            Method isBrewable = findMethodByParams(PotionBrewing.class, boolean.class, Potion.class);
            JsonObject brew = new JsonObject();
            brew.addProperty("water", (boolean) isBrewable.invoke(null, Potions.WATER));
            brew.addProperty("awkward", (boolean) isBrewable.invoke(null, Potions.AWKWARD));
            ctx.recordReturn("S42.potion.is_brewable", brew);

            List<Method> boolMethods = new ArrayList<>();
            for (Method m : PotionBrewing.class.getDeclaredMethods()) {
                if (m.getReturnType() == boolean.class && !Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (m.getReturnType() == boolean.class && Arrays.equals(m.getParameterTypes(),
                        new Class<?>[]{ItemStack.class, ItemStack.class})) {
                    m.setAccessible(true);
                    boolMethods.add(m);
                }
            }
            JsonObject bools = new JsonObject();
            bools.addProperty("count", boolMethods.size());
            bools.addProperty("water_wart", countTrueMethods(boolMethods, water, netherWart));
            bools.addProperty("awkward_gunpowder", countTrueMethods(boolMethods, awkward, gunpowder));
            bools.addProperty("water_gunpowder", countTrueMethods(boolMethods, water, gunpowder));
            ctx.recordReturn("S42.potion.has_mix", bools);

            Method mix = findMethodByParams(PotionBrewing.class, ItemStack.class, ItemStack.class, ItemStack.class);
            ctx.recordReturn("S42.potion.mix_wart", potionStackRecord((ItemStack) mix.invoke(null, netherWart, water)));
            ctx.recordReturn("S42.potion.mix_gunpowder", potionStackRecord((ItemStack) mix.invoke(null, gunpowder, awkward)));
            ctx.recordReturn("S42.potion.mix_invalid", potionStackRecord((ItemStack) mix.invoke(null, gunpowder, water)));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to invoke PotionBrewing methods", e);
        }
    }

    private static int countTrueMethods(List<Method> methods, ItemStack first, ItemStack second) throws Exception {
        int count = 0;
        for (Method m : methods) {
            if ((boolean) m.invoke(null, first, second)) {
                count++;
            }
        }
        return count;
    }

    private static JsonObject potionStackRecord(ItemStack stack) {
        JsonObject obj = new JsonObject();
        obj.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        obj.addProperty("count", stack.getCount());
        Potion potion = PotionUtils.getPotion(stack);
        obj.addProperty("potion", BuiltInRegistries.POTION.getKey(potion).toString());
        return obj;
    }

    // -------------------------------------------------------------------------
    // S43: Blocks#<clinit> (Task 23 blocks group: PoweredRailBlock isActivator flag)
    // -------------------------------------------------------------------------
    private static void runS43BlocksRails(ScenarioContext ctx) {
        PoweredRailBlock powered = (PoweredRailBlock) Blocks.POWERED_RAIL;
        PoweredRailBlock activator = (PoweredRailBlock) Blocks.ACTIVATOR_RAIL;
        JsonObject rails = new JsonObject();
        rails.addProperty("powered_is_activator", powered.isActivatorRail());
        rails.addProperty("activator_is_activator", activator.isActivatorRail());
        ctx.recordReturn("S43.blocks.rails", rails);
        JsonObject states = new JsonObject();
        states.addProperty("powered_states", powered.getStateDefinition().getPossibleStates().size());
        states.addProperty("activator_states", activator.getStateDefinition().getPossibleStates().size());
        ctx.recordReturn("S43.blocks.states", states);
    }

    // -------------------------------------------------------------------------
    // S44: Level#m_6325_ (getChunk) - Forge does not change this method; lithium @Overwrite anchor
    // -------------------------------------------------------------------------
    private static void runS44LevelGetChunk(ServerLevel level, ScenarioContext ctx) {
        ChunkAccess chunk = level.getChunk(87, 87);
        JsonObject first = new JsonObject();
        first.addProperty("x", chunk.getPos().x);
        first.addProperty("z", chunk.getPos().z);
        first.addProperty("isLevelChunk", chunk instanceof LevelChunk);
        ctx.recordReturn("S44.level.get_chunk", first);
        ChunkAccess chunk2 = level.getChunk(88, 88);
        JsonObject second = new JsonObject();
        second.addProperty("x", chunk2.getPos().x);
        second.addProperty("z", chunk2.getPos().z);
        second.addProperty("isLevelChunk", chunk2 instanceof LevelChunk);
        ctx.recordReturn("S44.level.get_chunk_second", second);
    }

    // -------------------------------------------------------------------------
    // S45: BaseSpawner#m_151311_ (serverTick)
    //      (Task 23 basespawner group: Forge checkSpawnPositionSpawner and onFinalizeSpawnSpawner)
    // -------------------------------------------------------------------------
    private static BaseSpawner newProbeSpawner() {
        return new BaseSpawner() {
            @Override
            public void broadcastEvent(Level pLevel, BlockPos pPos, int pId) {
            }
        };
    }

    private static BaseSpawner loadProbeSpawner(ServerLevel level, BlockPos pos) {
        BaseSpawner spawner = newProbeSpawner();
        CompoundTag spawnData = new CompoundTag();
        spawnData.putString("id", "minecraft:pig");
        ListTag posList = new ListTag();
        posList.add(DoubleTag.valueOf(pos.getX() + 0.5D));
        posList.add(DoubleTag.valueOf(pos.getY()));
        posList.add(DoubleTag.valueOf(pos.getZ() + 0.5D));
        spawnData.put("Pos", posList);
        CompoundTag wrapped = new CompoundTag();
        wrapped.put("entity", spawnData);
        CompoundTag nbt = new CompoundTag();
        nbt.putShort("Delay", (short) 0);
        nbt.putShort("MinSpawnDelay", (short) 0);
        nbt.putShort("MaxSpawnDelay", (short) 0);
        nbt.putShort("SpawnCount", (short) 1);
        nbt.putShort("MaxNearbyEntities", (short) 10);
        nbt.putShort("RequiredPlayerRange", (short) 16);
        nbt.putShort("SpawnRange", (short) 0);
        nbt.put("SpawnData", wrapped);
        spawner.load(level, pos, nbt);
        return spawner;
    }

    private static void runS45BaseSpawner(MinecraftServer server, ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 120, 1400);
        AABB box = new AABB(1390.0, 110.0, 1390.0, 1410.0, 135.0, 1410.0);
        final ServerPlayer[] playerRef = new ServerPlayer[1];
        final BaseSpawner[] spawnerRef = new BaseSpawner[1];
        final int[] mode = new int[1];
        final int[] posEvents = new int[1];
        final int[] finEvents = new int[1];
        final boolean[] posSpawnerNull = new boolean[1];
        final String[] posSpawnType = new String[1];
        final boolean[] finSpawnerMatches = new boolean[1];
        final boolean[] finTagPresent = new boolean[1];
        final boolean[] finCanceled = new boolean[1];
        final String[] finSpawnType = new String[1];

        Consumer<MobSpawnEvent.PositionCheck> posListener = event -> {
            if (playerRef[0] == null || !(event.getEntity() instanceof Pig)
                    || event.getEntity().distanceToSqr(playerRef[0]) > 400.0D) {
                return;
            }
            posEvents[0]++;
            posSpawnerNull[0] = event.getSpawner() == null;
            posSpawnType[0] = event.getSpawnType().name();
            if (mode[0] == 1) {
                event.setResult(Event.Result.ALLOW);
            } else if (mode[0] == 2) {
                event.setResult(Event.Result.DENY);
            }
        };
        Consumer<MobSpawnEvent.FinalizeSpawn> finListener = event -> {
            if (playerRef[0] == null || !(event.getEntity() instanceof Pig)
                    || event.getEntity().distanceToSqr(playerRef[0]) > 400.0D) {
                return;
            }
            finEvents[0]++;
            finSpawnerMatches[0] = event.getSpawner() == spawnerRef[0];
            finTagPresent[0] = event.getSpawnTag() != null && !event.getSpawnTag().isEmpty();
            finSpawnType[0] = event.getSpawnType().name();
            if (mode[0] == 3) {
                event.setCanceled(true);
            }
        };
        MinecraftForge.EVENT_BUS.addListener(posListener);
        MinecraftForge.EVENT_BUS.addListener(finListener);
        ServerPlayer player = null;
        boolean savedDoMobSpawning = level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        try {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(true, server);
            clearEntitiesOfType(level, box, Pig.class);
            level.setBlock(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), 2);
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000045"), "VerifierSpawner45"));
            player.setPos(1402.5, 120.0, 1400.5);
            playerRef[0] = player;
            RecordingPacketListener.RecordingConnection conn = new RecordingPacketListener.RecordingConnection(ctx, false);
            attachEmbeddedChannel(conn);
            server.getPlayerList().placeNewPlayer(conn, player);
            player.setPos(1402.5, 120.0, 1400.5);
            if (!level.players().contains(player)) {
                level.players().add(player);
            }

            String[] names = {"default", "allow", "deny", "cancel_finalize"};
            for (int c = 0; c < names.length; c++) {
                clearEntitiesOfType(level, box, Pig.class);
                mode[0] = c;
                posEvents[0] = 0;
                finEvents[0] = 0;
                posSpawnerNull[0] = false;
                posSpawnType[0] = null;
                finSpawnerMatches[0] = false;
                finTagPresent[0] = false;
                finCanceled[0] = false;
                finSpawnType[0] = null;
                BaseSpawner spawner = loadProbeSpawner(level, pos);
                spawnerRef[0] = spawner;
                spawner.serverTick(level, pos);
                JsonObject obj = new JsonObject();
                obj.addProperty("posEvents", posEvents[0]);
                obj.addProperty("posSpawnerNull", posSpawnerNull[0]);
                obj.addProperty("posSpawnType", posSpawnType[0] == null ? "NONE" : posSpawnType[0]);
                obj.addProperty("finEvents", finEvents[0]);
                obj.addProperty("finSpawnerMatches", finSpawnerMatches[0]);
                obj.addProperty("finTagPresent", finTagPresent[0]);
                obj.addProperty("finCanceled", finCanceled[0]);
                obj.addProperty("finSpawnType", finSpawnType[0] == null ? "NONE" : finSpawnType[0]);
                obj.addProperty("pigs", level.getEntitiesOfClass(Pig.class, box).size());
                ctx.recordReturn("S45.base_spawner." + names[c], obj);
            }
        } finally {
            playerRef[0] = null;
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(savedDoMobSpawning, server);
            if (player != null) {
                level.players().remove(player);
                if (server.getPlayerList().getPlayers().contains(player)) {
                    server.getPlayerList().remove(player);
                }
            }
            MinecraftForge.EVENT_BUS.unregister(posListener);
            MinecraftForge.EVENT_BUS.unregister(finListener);
            clearEntitiesOfType(level, box, Pig.class);
        }
    }

    // -------------------------------------------------------------------------
    // S46: Level#m_6933_ (setBlock)
    //      (Task 23 levelsetblock group: captureBlockSnapshots, immutable pos and onBlockStateChange hook)
    // -------------------------------------------------------------------------
    private static void runS46LevelSetBlock(ServerLevel level, ScenarioContext ctx) {
        BlockPos pos = new BlockPos(1400, 120, 1400);
        BlockPos torchPos = pos.east();
        boolean savedCapture = level.captureBlockSnapshots;
        try {
            level.captureBlockSnapshots = false;
            level.capturedBlockSnapshots.clear();
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(torchPos, Blocks.AIR.defaultBlockState(), 2);

            // Case 1: normal setBlock sends neighbor updates
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(torchPos, Blocks.REDSTONE_TORCH.defaultBlockState(), 2);
            boolean torchLitBefore = level.getBlockState(torchPos)
                    .getValue(net.minecraft.world.level.block.RedstoneTorchBlock.LIT);
            boolean ret1 = level.setBlock(pos, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            boolean torchLitAfter = level.getBlockState(torchPos)
                    .getValue(net.minecraft.world.level.block.RedstoneTorchBlock.LIT);
            JsonObject normal = new JsonObject();
            normal.addProperty("returned", ret1);
            normal.addProperty("stateIsRedstoneBlock", level.getBlockState(pos).is(Blocks.REDSTONE_BLOCK));
            normal.addProperty("torchLitBefore", torchLitBefore);
            normal.addProperty("torchLitAfter", torchLitAfter);
            ctx.recordReturn("S46.set_block.normal", normal);

            // Case 2: captureBlockSnapshots skips notifications and records snapshot
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(torchPos, Blocks.REDSTONE_TORCH.defaultBlockState(), 2);
            boolean torchLitBefore2 = level.getBlockState(torchPos)
                    .getValue(net.minecraft.world.level.block.RedstoneTorchBlock.LIT);
            int snapshotsBefore = level.capturedBlockSnapshots.size();
            boolean ret2;
            level.captureBlockSnapshots = true;
            try {
                ret2 = level.setBlock(pos, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            } finally {
                level.captureBlockSnapshots = false;
            }
            int snapshotDelta = level.capturedBlockSnapshots.size() - snapshotsBefore;
            boolean torchLitAfter2 = level.getBlockState(torchPos)
                    .getValue(net.minecraft.world.level.block.RedstoneTorchBlock.LIT);
            JsonObject capture = new JsonObject();
            capture.addProperty("returned", ret2);
            capture.addProperty("stateIsRedstoneBlock", level.getBlockState(pos).is(Blocks.REDSTONE_BLOCK));
            capture.addProperty("torchLitBefore", torchLitBefore2);
            capture.addProperty("torchLitAfter", torchLitAfter2);
            capture.addProperty("snapshotDelta", snapshotDelta);
            ctx.recordReturn("S46.set_block.capture", capture);
            level.capturedBlockSnapshots.clear();

            // Case 3: Forge onBlockStateChange hook on new state and immutable pos
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            TestBedBlock.STATE_CHANGE_CALLS = 0;
            TestBedBlock.STATE_CHANGE_POS_MUTABLE = false;
            BlockPos.MutableBlockPos mutable = pos.mutable();
            boolean ret3 = level.setBlock(mutable, TestMod.TEST_BED_BLOCK.get().defaultBlockState(), 3);
            int callsAfterBed = TestBedBlock.STATE_CHANGE_CALLS;
            boolean posMutableAfterBed = TestBedBlock.STATE_CHANGE_POS_MUTABLE;
            boolean ret4 = level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
            int callsAfterStone = TestBedBlock.STATE_CHANGE_CALLS;
            JsonObject hook = new JsonObject();
            hook.addProperty("returnedBed", ret3);
            hook.addProperty("callsAfterBed", callsAfterBed);
            hook.addProperty("posMutableAfterBed", posMutableAfterBed);
            hook.addProperty("returnedStone", ret4);
            hook.addProperty("callsAfterStone", callsAfterStone);
            hook.addProperty("stateIsStone", level.getBlockState(pos).is(Blocks.STONE));
            ctx.recordReturn("S46.set_block.state_change_hook", hook);
        } finally {
            level.captureBlockSnapshots = savedCapture;
            level.capturedBlockSnapshots.clear();
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(torchPos, Blocks.AIR.defaultBlockState(), 2);
            TestBedBlock.STATE_CHANGE_CALLS = 0;
            TestBedBlock.STATE_CHANGE_POS_MUTABLE = false;
        }
    }

    // -------------------------------------------------------------------------
    // S47: NaturalSpawner#m_220450_ (spawnMobsForChunkGeneration)
    //      (Task 23 natural group: Forge PositionCheck/FinalizeSpawn events at chunk generation)
    // -------------------------------------------------------------------------
    private static void runS47NaturalSpawner(ServerLevel level, ScenarioContext ctx) {
        ChunkPos cp = new ChunkPos(87, 87);
        AABB box = new AABB(cp.getMinBlockX(), level.getMinBuildHeight(), cp.getMinBlockZ(),
                cp.getMaxBlockX() + 1, level.getMaxBuildHeight(), cp.getMaxBlockZ() + 1);
        long savedDayTime = level.getDayTime();
        final boolean[] active = new boolean[1];
        final int[] mode = new int[1];
        final int[] events = new int[1];
        final int[] finalizeEvents = new int[1];
        final String[] spawnType = new String[1];
        Consumer<MobSpawnEvent.PositionCheck> posListener = event -> {
            if (!active[0]) {
                return;
            }
            Mob mob = event.getEntity();
            if (mob == null || !box.contains(mob.getX(), mob.getY(), mob.getZ())) {
                return;
            }
            events[0]++;
            spawnType[0] = event.getSpawnType().name();
            if (mode[0] == 1) {
                event.setResult(Event.Result.DENY);
            } else if (mode[0] == 2) {
                event.setResult(Event.Result.ALLOW);
            }
        };
        Consumer<MobSpawnEvent.FinalizeSpawn> finListener = event -> {
            if (!active[0]) {
                return;
            }
            Mob mob = event.getEntity();
            if (mob == null || !box.contains(mob.getX(), mob.getY(), mob.getZ())) {
                return;
            }
            finalizeEvents[0]++;
        };
        MinecraftForge.EVENT_BUS.addListener(posListener);
        MinecraftForge.EVENT_BUS.addListener(finListener);
        BlockState[] savedStates = new BlockState[16 * 16 * 6];
        try {
            level.setDayTime(6000L);
            level.updateSkyBrightness();
            LevelChunk chunk = level.getChunk(cp.x, cp.z);
            BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
            BlockState air = Blocks.AIR.defaultBlockState();
            int idx = 0;
            for (int x = cp.getMinBlockX(); x <= cp.getMaxBlockX(); x++) {
                for (int z = cp.getMinBlockZ(); z <= cp.getMaxBlockZ(); z++) {
                    for (int y = 100; y <= 105; y++) {
                        BlockPos p = new BlockPos(x, y, z);
                        savedStates[idx++] = level.getBlockState(p);
                    }
                    level.setBlock(new BlockPos(x, 100, z), grass, 2);
                    for (int y = 101; y <= 105; y++) {
                        level.setBlock(new BlockPos(x, y, z), air, 2);
                    }
                }
            }
            Heightmap hm = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES);
            for (int x = cp.getMinBlockX(); x <= cp.getMaxBlockX(); x++) {
                for (int z = cp.getMinBlockZ(); z <= cp.getMaxBlockZ(); z++) {
                    hm.update(x & 15, 100, z & 15, grass);
                }
            }
            Holder<Biome> plains = level.registryAccess().registryOrThrow(Registries.BIOME)
                    .getHolderOrThrow(Biomes.PLAINS);
            active[0] = true;
            for (int m = 0; m <= 2; m++) {
                for (Mob mob : level.getEntitiesOfClass(Mob.class, box)) {
                    mob.discard();
                }
                mode[0] = m;
                events[0] = 0;
                finalizeEvents[0] = 0;
                spawnType[0] = null;
                for (int seed : new int[]{132, 133, 134, 135, 136, 149, 150, 151, 152, 153}) {
                    NaturalSpawner.spawnMobsForChunkGeneration(level, plains, cp,
                            RandomSource.create(seed * 31L + 7L));
                }
                String modeName = m == 0 ? "default" : (m == 1 ? "deny" : "allow");
                JsonObject obj = new JsonObject();
                obj.addProperty("mode", modeName);
                obj.addProperty("hasPositionCheck", events[0] > 0);
                obj.addProperty("hasFinalize", finalizeEvents[0] > 0);
                obj.addProperty("spawnType", spawnType[0] == null ? "NONE" : spawnType[0]);
                int total = level.getEntitiesOfClass(Mob.class, box).size();
                obj.addProperty("hasMobs", total > 0);
                ctx.recordReturn("S47.natural." + modeName, obj);
            }
            active[0] = false;
        } finally {
            active[0] = false;
            MinecraftForge.EVENT_BUS.unregister(posListener);
            MinecraftForge.EVENT_BUS.unregister(finListener);
            for (Mob mob : level.getEntitiesOfClass(Mob.class, box)) {
                mob.discard();
            }
            int idx = 0;
            for (int x = cp.getMinBlockX(); x <= cp.getMaxBlockX(); x++) {
                for (int z = cp.getMinBlockZ(); z <= cp.getMaxBlockZ(); z++) {
                    for (int y = 100; y <= 105; y++) {
                        level.setBlock(new BlockPos(x, y, z), savedStates[idx++], 2);
                    }
                }
            }
            level.setDayTime(savedDayTime);
            level.updateSkyBrightness();
        }
    }

    // -------------------------------------------------------------------------
    // S48: StructureTemplate#m_230328_ (placeInWorld)
    //      (Task 23 structure group: Forge processBlockInfos/processEntityInfos hooks)
    // -------------------------------------------------------------------------
    private static final class S48Processor extends StructureProcessor {
        @Override
        public StructureTemplate.StructureBlockInfo processBlock(LevelReader level, BlockPos origin, BlockPos pivot,
                StructureTemplate.StructureBlockInfo original, StructureTemplate.StructureBlockInfo current,
                StructurePlaceSettings settings) {
            return current;
        }

        @Override
        public StructureTemplate.StructureBlockInfo process(LevelReader level, BlockPos origin, BlockPos pivot,
                StructureTemplate.StructureBlockInfo original, StructureTemplate.StructureBlockInfo current,
                StructurePlaceSettings settings, StructureTemplate template) {
            if (template != null && current.state().is(Blocks.GOLD_BLOCK)) {
                return new StructureTemplate.StructureBlockInfo(current.pos(),
                        Blocks.DIAMOND_BLOCK.defaultBlockState(), current.nbt());
            }
            return current;
        }

        @Override
        public StructureTemplate.StructureEntityInfo processEntity(LevelReader world, BlockPos seedPos,
                StructureTemplate.StructureEntityInfo rawEntityInfo, StructureTemplate.StructureEntityInfo entityInfo,
                StructurePlaceSettings placementSettings, StructureTemplate template) {
            CompoundTag nbt = entityInfo.nbt.copy();
            nbt.putBoolean("NoAI", true);
            nbt.putString("CustomName", "\"s48\"");
            return new StructureTemplate.StructureEntityInfo(entityInfo.pos, entityInfo.blockPos, nbt);
        }

        @Override
        protected StructureProcessorType<?> getType() {
            return StructureProcessorType.NOP;
        }
    }

    private static ListTag s48IntList(int... values) {
        ListTag tag = new ListTag();
        for (int v : values) {
            tag.add(IntTag.valueOf(v));
        }
        return tag;
    }

    private static ListTag s48DoubleList(double... values) {
        ListTag tag = new ListTag();
        for (double v : values) {
            tag.add(DoubleTag.valueOf(v));
        }
        return tag;
    }

    private static StructureTemplate buildS48Template(ServerLevel level) {
        CompoundTag tag = new CompoundTag();
        tag.put("size", s48IntList(1, 1, 1));
        CompoundTag paletteEntry = new CompoundTag();
        paletteEntry.putString("Name", "minecraft:gold_block");
        ListTag palette = new ListTag();
        palette.add(paletteEntry);
        tag.put("palette", palette);
        CompoundTag block = new CompoundTag();
        block.put("pos", s48IntList(0, 0, 0));
        block.putInt("state", 0);
        block.put("nbt", new CompoundTag());
        ListTag blocks = new ListTag();
        blocks.add(block);
        tag.put("blocks", blocks);
        CompoundTag entity = new CompoundTag();
        entity.put("pos", s48DoubleList(0.5D, 0.0D, 0.5D));
        entity.put("blockPos", s48IntList(0, 0, 0));
        CompoundTag entityNbt = new CompoundTag();
        entityNbt.putString("id", "minecraft:pig");
        entityNbt.putBoolean("NoAI", false);
        entity.put("nbt", entityNbt);
        ListTag entities = new ListTag();
        entities.add(entity);
        tag.put("entities", entities);
        StructureTemplate template = new StructureTemplate();
        template.load(level.registryAccess().lookupOrThrow(Registries.BLOCK), tag);
        return template;
    }

    private static void runS48StructureTemplate(ServerLevel level, ScenarioContext ctx) {
        BlockPos target = new BlockPos(1300, 120, 1310);
        AABB box = new AABB(1299.0, 119.0, 1309.0, 1302.0, 123.0, 1312.0);
        StructureTemplate template = buildS48Template(level);
        try {
            for (Entity e : level.getEntitiesOfClass(Entity.class, box)) {
                e.discard();
            }
            level.setBlock(target, Blocks.AIR.defaultBlockState(), 2);
            StructurePlaceSettings settings1 = new StructurePlaceSettings();
            settings1.addProcessor(new S48Processor());
            boolean placed1 = template.placeInWorld(level, target, target, settings1, RandomSource.create(1L), 2);
            JsonObject blockObj = new JsonObject();
            blockObj.addProperty("placed", placed1);
            blockObj.addProperty("state", BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()).toString());
            ctx.recordReturn("S48.structure.block_processor", blockObj);

            for (Entity e : level.getEntitiesOfClass(Entity.class, box)) {
                e.discard();
            }
            level.setBlock(target, Blocks.AIR.defaultBlockState(), 2);
            StructurePlaceSettings settings2 = new StructurePlaceSettings();
            settings2.addProcessor(new S48Processor());
            boolean placed2 = template.placeInWorld(level, target, target, settings2, RandomSource.create(2L), 2);
            List<Pig> pigs = level.getEntitiesOfClass(Pig.class, box);
            JsonObject entityObj = new JsonObject();
            entityObj.addProperty("placed", placed2);
            entityObj.addProperty("entities", pigs.size());
            if (!pigs.isEmpty()) {
                Pig pig = pigs.get(0);
                entityObj.addProperty("noAi", pig.isNoAi());
                entityObj.addProperty("customName",
                        pig.getCustomName() == null ? "NONE" : pig.getCustomName().getString());
            }
            ctx.recordReturn("S48.structure.entity_processor", entityObj);
        } finally {
            for (Entity e : level.getEntitiesOfClass(Entity.class, box)) {
                e.discard();
            }
            level.setBlock(target, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static Object getFieldValue(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Failed to read field " + field.getName(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Shared helpers
    // -------------------------------------------------------------------------
    private static int readCounter(ItemStack stack) {
        return stack.getCapability(TestCounterCapability.CAPABILITY)
                .map(TestCounterCapability.ITestCounter::getValue)
                .orElse(-1);
    }

    private static void writeCounter(ItemStack stack, int value) {
        stack.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(value));
    }

    private static void clearRegionEntities(ServerLevel level, AABB box) {
        for (Entity e : level.getEntities((Entity) null, box, ent -> ent instanceof ItemEntity || ent instanceof ExperienceOrb)) {
            e.discard();
        }
    }

    private static void recordSortedDropsAndOrbs(ServerLevel level, AABB box, ScenarioContext ctx, String cName) {
        List<ItemEntity> items = new ArrayList<>(level.getEntitiesOfClass(ItemEntity.class, box));
        items.sort(Comparator.comparing((ItemEntity ie) -> BuiltInRegistries.ITEM.getKey(ie.getItem().getItem()).toString())
                .thenComparingInt(ie -> ie.getItem().getCount()));
        JsonArray itemArr = new JsonArray();
        for (ItemEntity ie : items) {
            itemArr.add(NbtJson.itemStack(ie.getItem()));
        }

        List<ExperienceOrb> orbs = new ArrayList<>(level.getEntitiesOfClass(ExperienceOrb.class, box));
        List<Integer> expandedOrbValues = new ArrayList<>();
        int totalXp = 0;
        for (ExperienceOrb orb : orbs) {
            CompoundTag orbTag = new CompoundTag();
            orb.saveWithoutId(orbTag);
            int count = Math.max(1, orbTag.getShort("Count"));
            int val = orb.getValue();
            for (int c = 0; c < count; c++) {
                expandedOrbValues.add(val);
            }
            totalXp += val * count;
        }
        expandedOrbValues.sort(Integer::compareTo);
        JsonArray orbArr = new JsonArray();
        for (int v : expandedOrbValues) {
            orbArr.add(v);
        }

        JsonObject drops = new JsonObject();
        drops.addProperty("case", cName);
        drops.add("items", itemArr);
        drops.add("xpOrbValues", orbArr);
        drops.addProperty("totalXp", totalXp);
        ctx.recordEntityNbt("world_drops", drops);
    }

    private static <T> void recordRegistrySnapshot(ScenarioContext ctx, String regName, IForgeRegistry<T> registry) {
        TreeSet<String> allKeys = new TreeSet<>();
        JsonArray testModKeys = new JsonArray();
        for (ResourceLocation key : registry.getKeys()) {
            String s = key.toString();
            allKeys.add(s);
            if (TestMod.MOD_ID.equals(key.getNamespace())) {
                testModKeys.add(s);
            }
        }
        String digest;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String k : allKeys) {
                md.update(k.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            digest = HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        JsonObject data = new JsonObject();
        data.addProperty("count", allKeys.size());
        data.addProperty("sha256", digest);
        data.add("testModEntries", testModKeys);
        ctx.recordRegistry(regName, data);
    }
}
