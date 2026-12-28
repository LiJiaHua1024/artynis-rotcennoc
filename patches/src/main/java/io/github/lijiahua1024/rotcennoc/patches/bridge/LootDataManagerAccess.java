package io.github.lijiahua1024.rotcennoc.patches.bridge;

/**
 * Duck interface implemented by {@code LootTableReloadMixin} on {@code LootDataManager} so event
 * callbacks can restore Forge loot-table metadata without casting to a Mixin class.
 */
public interface LootDataManagerAccess {
    void artynis$restoreForgeLootTableMetadata();
}
