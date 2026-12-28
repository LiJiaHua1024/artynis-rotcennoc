package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LootDataManagerAccess;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.loot.v2.LootTableEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.loot.LootDataId;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Group 1 (LootTable) conflict companion:
 * {@code fabric-loot-api-v2}'s {@code LootManagerMixin#applyLootTableEvents} rebuilds every loaded
 * {@link LootTable} via {@code FabricLootTableBuilder.copyOf(table).build()}, discarding Forge's
 * {@code lootTableId} and {@code isFrozen} metadata set during {@code ForgeHooks#loadLootTable}.
 * Registering a post-default {@link LootTableEvents#ALL_LOADED} phase restores {@code lootTableId}
 * and {@code freeze()} on every non-empty loaded {@link LootTable} after all Fabric REPLACE/MODIFY
 * listeners finish.
 */
@Mixin(LootDataManager.class)
public abstract class LootTableReloadMixin implements LootDataManagerAccess {
    @Unique
    private static final ResourceLocation ARTYNIS_POST_LOOT_LOAD_PHASE =
            new ResourceLocation("artynis_rotcennoc", "restore_forge_loot_metadata");

    @Unique
    private static final AtomicBoolean ARTYNIS_LISTENER_REGISTERED = new AtomicBoolean(false);

    @Shadow
    private Map<LootDataId<?>, ?> elements;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void artynis$registerPostLootLoadHook(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (ARTYNIS_LISTENER_REGISTERED.compareAndSet(false, true)) {
            LootTableEvents.ALL_LOADED.addPhaseOrdering(Event.DEFAULT_PHASE, ARTYNIS_POST_LOOT_LOAD_PHASE);
            LootTableEvents.ALL_LOADED.register(ARTYNIS_POST_LOOT_LOAD_PHASE, (resourceManager, lootManager) -> {
                if (!KernelConfig.isEnabled()) {
                    return;
                }
                ((LootDataManagerAccess) lootManager).artynis$restoreForgeLootTableMetadata();
            });
        }
    }

    @Override
    public void artynis$restoreForgeLootTableMetadata() {
        Map<LootDataId<?>, ?> current = this.elements;
        if (current == null || current.isEmpty()) {
            return;
        }
        for (Map.Entry<LootDataId<?>, ?> entry : current.entrySet()) {
            LootDataId<?> key = entry.getKey();
            if (key == LootDataManager.EMPTY_LOOT_TABLE_KEY) {
                continue;
            }
            Object val = entry.getValue();
            if (val instanceof LootTable table && table != LootTable.EMPTY) {
                if (ForgeRuntimeBridge.getLootTableId(table) == null) {
                    ForgeRuntimeBridge.setLootTableId(table, key.location());
                }
                if (!ForgeRuntimeBridge.isLootTableFrozen(table)) {
                    ForgeRuntimeBridge.freezeLootTable(table);
                }
            }
        }
    }
}
