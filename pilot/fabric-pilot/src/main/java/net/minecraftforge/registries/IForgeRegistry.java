package net.minecraftforge.registries;

import net.minecraft.core.Holder;

public interface IForgeRegistry<V> {
    Holder.Reference<V> getDelegateOrThrow(V value);
}
