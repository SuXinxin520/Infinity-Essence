package com.infinity.essence.mixin.core;

import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.registry.ModAttachments;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ensures Essence-logged vanilla waterloggable blocks emit Essence's native light level (14)
 * across live updates and chunk reloads, and return to normal lighting when scooped.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
@Mixin(BlockLightEngine.class)
public abstract class BlockLightEngineMixin extends LightEngine {

    @Unique
    private static final int ESSENCE_LIGHT_LEVEL = 14;

    @Shadow
    @Final
    private BlockPos.MutableBlockPos mutablePos;

    protected BlockLightEngineMixin(LightChunkGetter chunkSource, LayerLightSectionStorage storage) {
        super(chunkSource, storage);
    }

    @ModifyVariable(method = "getEmission", at = @At("STORE"), ordinal = 0)
    private int infinity_essence$addEssenceLoggedLightEmission(int originalEmission, long posLong, BlockState state) {
        if (originalEmission >= ESSENCE_LIGHT_LEVEL) {
            return originalEmission;
        }
        if (EssenceLogManager.isEssenceLogged(this.chunkSource.getLevel(), this.mutablePos.set(posLong))) {
            return ESSENCE_LIGHT_LEVEL;
        }
        return originalEmission;
    }

    @Inject(method = "propagateLightSources", at = @At("TAIL"))
    private void infinity_essence$propagateEssenceLoggedLightSources(ChunkPos chunkPos, CallbackInfo ci) {
        LightChunk lightChunk = this.chunkSource.getChunkForLighting(chunkPos.x, chunkPos.z);
        if (!(lightChunk instanceof LevelChunk chunk) || !chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return;
        }
        for (BlockPos pos : chunk.getData(ModAttachments.ESSENCE_LOGGED).snapshotAllPositions()) {
            BlockState state = chunk.getBlockState(pos);
            this.enqueueIncrease(pos.asLong(), LightEngine.QueueEntry.increaseLightFromEmission(ESSENCE_LIGHT_LEVEL, isEmptyShape(state)));
        }
    }
}
