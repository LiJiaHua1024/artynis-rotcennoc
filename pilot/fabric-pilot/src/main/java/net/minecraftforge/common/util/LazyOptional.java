package net.minecraftforge.common.util;

public class LazyOptional<T> {
    private static final LazyOptional<?> EMPTY = new LazyOptional<>();

    @SuppressWarnings("unchecked")
    public static <T> LazyOptional<T> empty() {
        return (LazyOptional<T>) EMPTY;
    }

    public boolean isPresent() {
        return false;
    }
}
