package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisLootBridge;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

import org.jetbrains.annotations.Nullable;
import java.util.Arrays;

/**
 * Hand-written conflict patch for LootTable (D8):
 * Forge changes LootTable.pools (field_943) from LootPool[] to List<LootPool>, which conflicts with
 * Fabric API's LootTableAccessor (@Accessor("pools") LootPool[] fabric_getPools()).
 * PatchEngine keeps pools as LootPool[] and already adds Forge's isFrozen/checkFrozen/lootTableId
 * members; this Mixin implements Forge's freeze/getPool/removePool/addPool API directly on LootPool[].
 */
@Mixin(LootTable.class)
public abstract class LootTableMixin {
    @Shadow
    @Final
    @Mutable
    LootPool[] pools;

    @Shadow(remap = false)
    private boolean isFrozen;

    @Shadow(remap = false)
    private void checkFrozen() {
        throw new AssertionError();
    }

    public void freeze() {
        this.isFrozen = true;
        for (LootPool pool : this.pools) {
            ArtynisLootBridge.freezePool(pool);
        }
    }

    @Nullable
    public LootPool getPool(String name) {
        for (LootPool pool : this.pools) {
            if (name.equals(ArtynisLootBridge.getPoolName(pool))) {
                return pool;
            }
        }
        return null;
    }

    @Nullable
    public LootPool removePool(String name) {
        this.checkFrozen();
        LootPool[] cur = this.pools;
        for (int i = 0; i < cur.length; i++) {
            LootPool pool = cur[i];
            if (name.equals(ArtynisLootBridge.getPoolName(pool))) {
                LootPool[] next = new LootPool[cur.length - 1];
                System.arraycopy(cur, 0, next, 0, i);
                System.arraycopy(cur, i + 1, next, i, cur.length - i - 1);
                this.pools = next;
                return pool;
            }
        }
        return null;
    }

    public void addPool(LootPool pool) {
        this.checkFrozen();
        String newName = ArtynisLootBridge.getPoolName(pool);
        for (LootPool existing : this.pools) {
            String existingName = ArtynisLootBridge.getPoolName(existing);
            if (existing == pool || (existingName != null && existingName.equals(newName))) {
                throw new RuntimeException("Attempted to add a duplicate pool to loot table: " + newName);
            }
        }
        LootPool[] next = Arrays.copyOf(this.pools, this.pools.length + 1);
        next[this.pools.length] = pool;
        this.pools = next;
    }
}
