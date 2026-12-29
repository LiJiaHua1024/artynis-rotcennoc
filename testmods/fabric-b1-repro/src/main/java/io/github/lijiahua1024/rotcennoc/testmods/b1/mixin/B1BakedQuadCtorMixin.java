package io.github.lijiahua1024.rotcennoc.testmods.b1.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.b1.B1QuadAccess;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BakedQuad.class)
public abstract class B1BakedQuadCtorMixin implements B1QuadAccess {
    @Unique
    private Object artynisB1$returnTag;

    @Unique
    private int artynisB1$returnHits;

    @Unique
    private Object artynisB1$tailParamTag;

    @Unique
    private int artynisB1$tailParamHits;

    @Inject(
            method = "<init>([IILnet/minecraft/core/Direction;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Z)V",
            at = @At("RETURN")
    )
    private void artynisB1$onCtorReturn(CallbackInfo ci) {
        this.artynisB1$returnTag = "RETURN_INITIALIZED";
        this.artynisB1$returnHits++;
    }

    @Inject(
            method = "<init>([IILnet/minecraft/core/Direction;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Z)V",
            at = @At("TAIL")
    )
    private void artynisB1$onCtorTailWithParams(
            int[] vertices,
            int tintIndex,
            Direction direction,
            TextureAtlasSprite sprite,
            boolean shade,
            CallbackInfo ci
    ) {
        this.artynisB1$tailParamTag = direction != null ? direction.getName() : "NULL_DIRECTION";
        this.artynisB1$tailParamHits++;
    }

    @Override
    public Object artynisB1$getReturnTag() {
        return this.artynisB1$returnTag;
    }

    @Override
    public int artynisB1$getReturnHits() {
        return this.artynisB1$returnHits;
    }

    @Override
    public Object artynisB1$getTailParamTag() {
        return this.artynisB1$tailParamTag;
    }

    @Override
    public int artynisB1$getTailParamHits() {
        return this.artynisB1$tailParamHits;
    }
}
