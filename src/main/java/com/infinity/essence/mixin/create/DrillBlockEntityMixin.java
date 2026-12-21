package com.infinity.essence.mixin.create;

import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.simibubi.create.content.kinetics.base.BlockBreakingKineticBlockEntity;
import com.simibubi.create.content.kinetics.belt.behaviour.DirectBeltInputBehaviour;
import com.simibubi.create.content.kinetics.drill.DrillBlockEntity;
import com.simibubi.create.content.logistics.chute.ChuteBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Genuine Create Mechanical Drill cobblegen optimization for Essence + Water generators.
 * Never destroys or regenerates the target block — only outputs drops and resets drill progress,
 * matching Create's native DrillBlockEntity#optimiseCobbleGen (plus passing the real BlockEntity
 * so EssenceCrystalBlock drops properly too).
 */
@Mixin(value = DrillBlockEntity.class, remap = false)
public abstract class DrillBlockEntityMixin extends BlockBreakingKineticBlockEntity {

    protected DrillBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Inject(method = "optimiseCobbleGen", at = @At("HEAD"), cancellable = true)
    private void infinity_essence$optimiseEssenceGen(BlockState stateToBreak, CallbackInfoReturnable<Boolean> cir) {
        if (!ModConfigs.enableCreateDrillCompat) {
            return;
        }
        if (!(this.level instanceof ServerLevel sl)) {
            return;
        }

        BlockPos targetPos = this.breakingPos != null ? this.breakingPos : getBreakingPos();
        if (targetPos == null) {
            return;
        }

        DirectBeltInputBehaviour inv =
                BlockEntityBehaviour.get(sl, targetPos.below(), DirectBeltInputBehaviour.TYPE);
        BlockEntity blockEntityBelow = sl.getBlockEntity(targetPos.below());
        BlockEntity blockEntityAbove = sl.getBlockEntity(targetPos.above());

        boolean hasBelt = inv != null;
        boolean hasHopper = !hasBelt && blockEntityBelow instanceof HopperBlockEntity;
        boolean hasUpChute = !hasBelt && !hasHopper
                && blockEntityAbove instanceof ChuteBlockEntity chute
                && chute.getItemMotion() > 0;
        boolean hasCollector = hasBelt || hasHopper || hasUpChute;

        if (!hasCollector && !ModConfigs.drillOptimizeWithoutCollector) {
            return;
        }

        if (!EssenceLiquidBlock.matchesGeneratorOutput(sl, targetPos, stateToBreak)) {
            return;
        }

        if (sl.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
            BlockEntity targetBe = sl.getBlockEntity(targetPos);
            List<ItemStack> drops = Block.getDrops(stateToBreak, sl, targetPos, targetBe);

            if (hasBelt) {
                for (ItemStack stack : drops) {
                    if (!stack.isEmpty()) {
                        inv.handleInsertion(stack, Direction.UP, false);
                    }
                }
            } else if (hasHopper && blockEntityBelow instanceof HopperBlockEntity hbe) {
                IItemHandler handler = sl.getCapability(Capabilities.ItemHandler.BLOCK, hbe.getBlockPos(), null);
                if (handler != null) {
                    for (ItemStack stack : drops) {
                        if (!stack.isEmpty()) {
                            ItemHandlerHelper.insertItemStacked(handler, stack, false);
                        }
                    }
                }
            } else if (hasUpChute && blockEntityAbove instanceof ChuteBlockEntity chute) {
                for (ItemStack stack : drops) {
                    if (!stack.isEmpty() && chute.getItem().isEmpty()) {
                        chute.setItem(stack, 0);
                    }
                }
            } else {
                // No collector present, but drillOptimizeWithoutCollector is enabled:
                // spawn drops cleanly above (or toward the drill) without destroying the block.
                Vec3 spawnPos;
                if (!sl.getBlockState(targetPos.above()).blocksMotion()) {
                    spawnPos = new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 1.05, targetPos.getZ() + 0.5);
                } else {
                    Vec3 towardDrill = Vec3.atCenterOf(this.worldPosition).subtract(Vec3.atCenterOf(targetPos)).scale(0.6);
                    spawnPos = Vec3.atCenterOf(targetPos).add(towardDrill);
                }
                for (ItemStack stack : drops) {
                    if (!stack.isEmpty()) {
                        ItemEntity entity = new ItemEntity(sl, spawnPos.x, spawnPos.y, spawnPos.z, stack);
                        entity.setDefaultPickUpDelay();
                        entity.setDeltaMovement(Vec3.ZERO);
                        sl.addFreshEntity(entity);
                    }
                }
            }
        }

        sl.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, targetPos, Block.getId(stateToBreak));
        cir.setReturnValue(true);
    }
}
