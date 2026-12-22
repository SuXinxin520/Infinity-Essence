package com.infinity.essence.mixin.core;

import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.registry.ModFluids;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Ensures chunk-meshing fluid queries (height averaging, flow direction, face culling)
 * see Essence-logged vanilla waterloggable blocks natively as ESSENCE_SOURCE.
 */
@Mixin(RenderChunkRegion.class)
public abstract class RenderChunkRegionMixin {

    @Shadow
    @Final
    protected Level level;

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$getEssenceLoggedFluidState(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
        if (EssenceLogManager.isEssenceLogged(this.level, pos)) {
            cir.setReturnValue(ModFluids.ESSENCE_SOURCE.get().getSource(false));
        }
    }
}
