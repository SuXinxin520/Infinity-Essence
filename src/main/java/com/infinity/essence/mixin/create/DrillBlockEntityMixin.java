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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Genuine Create Mechanical Drill cobblegen optimization for Essence + Water generators.
 * Never destroys or regenerates the target block — only outputs drops and resets drill progress,
 * matching Create's native DrillBlockEntity#optimiseCobbleGen (plus passing the real BlockEntity
 * so EssenceCrystalBlock drops properly, and safely overflowing drops instead of voiding them
 * whenever a chute's bottom is blocked or any collector is full).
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
            List<ItemStack> leftovers = new ArrayList<>();

            if (hasBelt) {
                for (ItemStack stack : drops) {
                    if (stack.isEmpty()) continue;
                    ItemStack remainder = inv.handleInsertion(stack.copy(), Direction.UP, false);
                    if (!remainder.isEmpty()
                            && blockEntityBelow instanceof ChuteBlockEntity chute
                            && chute.getItemMotion() <= 0
                            && infinity_essence$canChuteOutputDownward(sl, chute.getBlockPos(), remainder)) {
                        remainder = infinity_essence$tryStackIntoChute(sl, chute, remainder);
                    }
                    if (!remainder.isEmpty()) {
                        leftovers.add(remainder);
                    }
                }
            } else if (hasHopper && blockEntityBelow instanceof HopperBlockEntity hbe) {
                IItemHandler handler = sl.getCapability(Capabilities.ItemHandler.BLOCK, hbe.getBlockPos(), null);
                for (ItemStack stack : drops) {
                    if (stack.isEmpty()) continue;
                    if (handler != null) {
                        ItemStack remainder = ItemHandlerHelper.insertItemStacked(handler, stack.copy(), false);
                        if (!remainder.isEmpty()) {
                            leftovers.add(remainder);
                        }
                    } else {
                        leftovers.add(stack.copy());
                    }
                }
            } else if (hasUpChute && blockEntityAbove instanceof ChuteBlockEntity chute) {
                for (ItemStack stack : drops) {
                    if (stack.isEmpty()) continue;
                    if (chute.getItem().isEmpty()) {
                        chute.setItem(stack.copy(), 0);
                    } else {
                        leftovers.add(stack.copy());
                    }
                }
            } else {
                for (ItemStack stack : drops) {
                    if (!stack.isEmpty()) {
                        leftovers.add(stack.copy());
                    }
                }
            }

            if (!leftovers.isEmpty()) {
                infinity_essence$spawnOverflowDrops(sl, targetPos, leftovers);
            }
        }

        sl.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, targetPos, Block.getId(stateToBreak));
        cir.setReturnValue(true);
    }

    /**
     * Checks whether a downward chute at {@code chutePos} actually has an open/accepting downward exit
     * (open air, chained chute, or container/belt with space). Returns false when the chute's bottom is
     * plugged by a solid block or a completely full container.
     */
    @Unique
    private static boolean infinity_essence$canChuteOutputDownward(ServerLevel sl, BlockPos chutePos, ItemStack sample) {
        BlockPos below = chutePos.below();
        BlockState belowState = sl.getBlockState(below);
        if (!belowState.blocksMotion()) {
            return true;
        }
        BlockEntity belowBe = sl.getBlockEntity(below);
        if (belowBe instanceof ChuteBlockEntity) {
            return true;
        }
        IItemHandler handler = sl.getCapability(Capabilities.ItemHandler.BLOCK, below, Direction.UP);
        if (handler != null) {
            ItemStack sim = ItemHandlerHelper.insertItemStacked(handler, sample.copy(), true);
            return sim.getCount() < sample.getCount();
        }
        DirectBeltInputBehaviour belowBelt = BlockEntityBehaviour.get(sl, below, DirectBeltInputBehaviour.TYPE);
        if (belowBelt != null) {
            ItemStack sim = belowBelt.handleInsertion(sample.copy(), Direction.UP, true);
            return sim.getCount() < sample.getCount();
        }
        return false;
    }

    /**
     * When a fast drill breaks blocks quicker than an open chute finishes dropping the previous stack,
     * safely merges identical items into the falling stack inside the chute without resetting its position.
     */
    @Unique
    private static ItemStack infinity_essence$tryStackIntoChute(ServerLevel sl, ChuteBlockEntity chute, ItemStack incoming) {
        ItemStack existing = chute.getItem();
        if (existing.isEmpty() || !ItemStack.isSameItemSameComponents(existing, incoming)) {
            return incoming;
        }
        int room = existing.getMaxStackSize() - existing.getCount();
        if (room <= 0) {
            return incoming;
        }
        int toAdd = Math.min(room, incoming.getCount());
        existing.grow(toAdd);
        chute.setChanged();
        BlockState state = chute.getBlockState();
        sl.sendBlockUpdated(chute.getBlockPos(), state, state, Block.UPDATE_CLIENTS);
        if (toAdd >= incoming.getCount()) {
            return ItemStack.EMPTY;
        }
        ItemStack rem = incoming.copy();
        rem.shrink(toAdd);
        return rem;
    }

    @Unique
    private void infinity_essence$spawnOverflowDrops(ServerLevel sl, BlockPos targetPos, List<ItemStack> leftovers) {
        Vec3 spawnPos = infinity_essence$findDropSpawnPos(sl, targetPos);
        AABB scanBox = new AABB(spawnPos, spawnPos).inflate(1.5);
        List<ItemEntity> nearbyItems = sl.getEntitiesOfClass(ItemEntity.class, scanBox,
                e -> e.isAlive() && !e.getItem().isEmpty());
        int nearbyCount = nearbyItems.size();
        int maxNearby = Math.max(1, ModConfigs.dropItemMaxNearbyEntities);

        for (ItemStack stack : leftovers) {
            if (stack.isEmpty()) continue;
            ItemStack remaining = stack.copy();

            // Merge into existing nearby stacks first so items stay compact and never waste entity slots.
            for (ItemEntity existingEntity : nearbyItems) {
                ItemStack existingStack = existingEntity.getItem();
                if (existingStack.isEmpty() || !ItemStack.isSameItemSameComponents(existingStack, remaining)) {
                    continue;
                }
                int room = existingStack.getMaxStackSize() - existingStack.getCount();
                if (room <= 0) continue;
                int add = Math.min(room, remaining.getCount());
                existingStack.grow(add);
                existingEntity.setItem(existingStack);
                remaining.shrink(add);
                if (remaining.isEmpty()) {
                    break;
                }
            }

            if (!remaining.isEmpty() && nearbyCount < maxNearby) {
                ItemEntity entity = new ItemEntity(sl, spawnPos.x, spawnPos.y, spawnPos.z, remaining);
                entity.setDefaultPickUpDelay();
                entity.setDeltaMovement(0.0, 0.06, 0.0);
                sl.addFreshEntity(entity);
                nearbyItems.add(entity);
                nearbyCount++;
            }
        }
    }

    @Unique
    private Vec3 infinity_essence$findDropSpawnPos(ServerLevel sl, BlockPos targetPos) {
        BlockPos above = targetPos.above();
        BlockState aboveState = sl.getBlockState(above);
        if (!aboveState.blocksMotion() && aboveState.getFluidState().isEmpty()) {
            return new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 1.05, targetPos.getZ() + 0.5);
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adj = targetPos.relative(dir);
            if (adj.equals(this.worldPosition)) continue;
            BlockState adjState = sl.getBlockState(adj);
            if (!adjState.blocksMotion() && adjState.getFluidState().isEmpty()) {
                return Vec3.atCenterOf(adj);
            }
        }
        if (!aboveState.blocksMotion()) {
            return new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 1.05, targetPos.getZ() + 0.5);
        }
        Vec3 towardDrill = Vec3.atCenterOf(this.worldPosition).subtract(Vec3.atCenterOf(targetPos)).scale(0.6);
        return Vec3.atCenterOf(targetPos).add(towardDrill);
    }
}
