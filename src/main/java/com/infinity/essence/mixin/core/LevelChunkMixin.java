package com.infinity.essence.mixin.core;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogHelper;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Core mixin enabling vanilla waterloggable blocks (Slabs, Stairs, Trapdoors, Fences, Leaves, Chests, etc.)
 * to hold Essence ("含原液") seamlessly via the per-chunk ModAttachments.ESSENCE_LOGGED attachment.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {

    @Shadow
    @Final
    Level level;

    @Unique
    private static final ThreadLocal<Deque<TransitionFrame>> infinity_essence$FRAMES =
            ThreadLocal.withInitial(ArrayDeque::new);

    @Unique
    private record TransitionFrame(
            LevelChunk chunk,
            BlockPos pos,
            @Nullable EssenceLogEntry existingLogged,
            @Nullable EssenceLogEntry capturedFromSource,
            @Nullable BlockPos previousPreservedWaypoint
    ) {}

    @Inject(method = "getFluidState(III)Lnet/minecraft/world/level/material/FluidState;", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$getEssenceLoggedFluidState(int x, int y, int z, CallbackInfoReturnable<FluidState> cir) {
        LevelChunk self = (LevelChunk) (Object) this;
        if (EssenceLogManager.isEssenceLoggedInChunk(self, x, y, z)) {
            cir.setReturnValue(ModFluids.ESSENCE_SOURCE.get().getSource(false));
        }
    }

    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void infinity_essence$beforeSetBlockState(BlockPos pos, BlockState newState, boolean isMoving,
                                                      CallbackInfoReturnable<BlockState> cir) {
        LevelChunk self = (LevelChunk) (Object) this;
        EssenceLogEntry existingLogged = EssenceLogManager.getEntryInChunk(self, pos);

        EssenceLogEntry capturedFromSource = null;
        if (existingLogged == null && !this.level.isClientSide && EssenceLogHelper.canBeEssenceLogged(null, this.level, pos, newState)) {
            BlockState oldState = self.getBlockState(pos);
            if (oldState.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                    && oldState.hasProperty(LiquidBlock.LEVEL)
                    && oldState.getValue(LiquidBlock.LEVEL) == 0) {
                if (self.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
                    capturedFromSource = EssenceLogEntry.of(be.getBoundBlockId(), be.getBoundItemId(), be.getBoundExtraNbt());
                } else {
                    capturedFromSource = EssenceLogEntry.UNBOUND;
                }
            }
        }

        if (existingLogged != null || capturedFromSource != null) {
            BlockPos prevPreserved = EssenceLogManager.PRESERVING_WAYPOINT_POS.get();
            // Preserve Ender Pearl waypoint if transitioning ESSENCE_FLUID_BLOCK <-> Essence-logged block
            boolean shouldPreserveWaypoint = (capturedFromSource != null)
                    || (existingLogged != null && (newState.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                    || EssenceLogHelper.canStayEssenceLogged(newState)));
            if (shouldPreserveWaypoint) {
                EssenceLogManager.PRESERVING_WAYPOINT_POS.set(pos.immutable());
            }
            infinity_essence$FRAMES.get().push(new TransitionFrame(self, pos.immutable(), existingLogged, capturedFromSource, prevPreserved));
        }
    }

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void infinity_essence$afterSetBlockState(BlockPos pos, BlockState newState, boolean isMoving,
                                                     CallbackInfoReturnable<BlockState> cir) {
        Deque<TransitionFrame> stack = infinity_essence$FRAMES.get();
        if (stack.isEmpty()) {
            return;
        }
        LevelChunk self = (LevelChunk) (Object) this;
        TransitionFrame top = stack.peek();
        if (top == null || top.chunk() != self || !top.pos().equals(pos)) {
            return;
        }
        stack.pop();

        try {
            // null return means no state change occurred
            if (cir.getReturnValue() == null) {
                return;
            }

            if (top.existingLogged() != null) {
                EssenceLogEntry entry = top.existingLogged();
                if (newState.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())) {
                    // Waterlogged block was broken -> Level#destroyBlock left ESSENCE_FLUID_BLOCK behind;
                    // transfer bound data into the new EssenceFluidBlockEntity and clear the chunk attachment!
                    if (self.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be) {
                        if (entry.hasBoundTarget()) {
                            be.setBoundData(entry.boundBlockId(), entry.boundItemId(), entry.boundExtraNbt());
                        } else {
                            be.clearBoundData();
                        }
                    }
                    EssenceLogManager.removeEssenceLogged(this.level, pos, false, !this.level.isClientSide);
                } else if (EssenceLogHelper.canStayEssenceLogged(newState)) {
                    // Block state updated in-place (e.g., trapdoor toggled, stair rotated, fence connected) -> keep Essence!
                    if (this.level instanceof ServerLevel sl) {
                        sl.scheduleTick(pos, ModFluids.ESSENCE_SOURCE.get(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
                    }
                } else {
                    // Replaced by solid block, DOUBLE slab, WATERLOGGED=true, or /setblock air -> clear Essence
                    EssenceLogManager.removeEssenceLogged(this.level, pos, true, !this.level.isClientSide);
                }
            } else if (top.capturedFromSource() != null && !this.level.isClientSide) {
                // Waterloggable block was placed directly into an existing Essence source block -> auto Essence-log it!
                if (EssenceLogHelper.canStayEssenceLogged(newState)) {
                    EssenceLogManager.setEssenceLogged(this.level, pos, top.capturedFromSource(), true);
                }
            }
        } finally {
            if (top.previousPreservedWaypoint() != null) {
                EssenceLogManager.PRESERVING_WAYPOINT_POS.set(top.previousPreservedWaypoint());
            } else {
                EssenceLogManager.PRESERVING_WAYPOINT_POS.remove();
            }
        }
    }
}
