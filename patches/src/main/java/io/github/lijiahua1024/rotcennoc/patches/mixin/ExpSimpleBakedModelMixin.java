package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.Supplier;

@Mixin(SimpleBakedModel.class)
public abstract class ExpSimpleBakedModelMixin implements FabricBakedModel {
    @Override
    public boolean isVanillaAdapter() {
        return ArtynisFrapiBridge.isVanillaAdapter((BakedModel) (Object) this);
    }

    @Override
    public void emitBlockQuads(
            BlockAndTintGetter blockView,
            BlockState state,
            BlockPos pos,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        ArtynisFrapiBridge.emitBlockQuads((BakedModel) (Object) this, blockView, state, pos, randomSupplier, context);
    }

    @Override
    public void emitItemQuads(
            ItemStack stack,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        ArtynisFrapiBridge.emitItemQuads((BakedModel) (Object) this, stack, randomSupplier, context);
    }
}
