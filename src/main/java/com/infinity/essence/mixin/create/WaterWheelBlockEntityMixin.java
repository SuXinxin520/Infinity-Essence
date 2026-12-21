package com.infinity.essence.mixin.create;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModFluids;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.waterwheel.WaterWheelBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Create Water Wheel & Large Water Wheel compatibility when driven by flowing Essence.
 * Default is 4x vanilla RPM and 4x vanilla total stress capacity (SU), configurable via
 * MULTIPLY or FIXED modes for both speed and stress with live hot-reload support.
 */
@Mixin(value = WaterWheelBlockEntity.class, remap = false)
public abstract class WaterWheelBlockEntityMixin extends GeneratingKineticBlockEntity {

    @Shadow
    public int flowScore;

    @Shadow
    protected abstract int getSize();

    @Shadow
    protected abstract Direction.Axis getAxis();

    @Shadow
    protected abstract Set<BlockPos> getOffsetsToCheck();

    @Shadow
    public abstract Vec3 getFlowVectorAtPosition(BlockPos pos);

    @Unique
    private static final String INFINITY_ESSENCE$TAG_DRIVEN = "InfinityEssenceDriven";

    @Unique
    private boolean infinity_essence$drivenByEssence;

    @Unique
    private boolean infinity_essence$prevDrivenSnapshot;

    @Unique
    private int infinity_essence$prevFlowScoreSnapshot;

    @Unique
    private float infinity_essence$lastAppliedSpeed = Float.NaN;

    @Unique
    private float infinity_essence$lastAppliedCapacity = Float.NaN;

    protected WaterWheelBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Inject(method = "determineAndApplyFlowScore", at = @At("HEAD"))
    private void infinity_essence$beforeDetermineFlow(CallbackInfo ci) {
        this.infinity_essence$prevDrivenSnapshot = this.infinity_essence$drivenByEssence;
        this.infinity_essence$prevFlowScoreSnapshot = this.flowScore;
        this.infinity_essence$drivenByEssence = infinity_essence$detectFlowingEssence();
    }

    @Inject(method = "determineAndApplyFlowScore", at = @At("TAIL"))
    private void infinity_essence$afterDetermineFlow(CallbackInfo ci) {
        if (this.level == null || this.level.isClientSide) {
            return;
        }
        float currentSpeed = getGeneratedSpeed();
        float currentCapacity = calculateAddedStressCapacity();
        boolean changed = (this.infinity_essence$prevDrivenSnapshot != this.infinity_essence$drivenByEssence)
                || Float.isNaN(this.infinity_essence$lastAppliedSpeed)
                || Math.abs(currentSpeed - this.infinity_essence$lastAppliedSpeed) > 1e-4f
                || Math.abs(currentCapacity - this.infinity_essence$lastAppliedCapacity) > 1e-4f;

        this.infinity_essence$lastAppliedSpeed = currentSpeed;
        this.infinity_essence$lastAppliedCapacity = currentCapacity;

        // If flowScore changed, Create's setFlowScoreAndUpdate already called updateGeneratedRotation()
        // with our updated infinity_essence$drivenByEssence. Only trigger an extra update when flowScore
        // stayed identical (e.g., Water swapped to Essence, or hot-reloaded config values changed).
        if (changed && this.flowScore == this.infinity_essence$prevFlowScoreSnapshot) {
            updateGeneratedRotation();
            setChanged();
        }
    }

    @Inject(method = "getGeneratedSpeed", at = @At("RETURN"), cancellable = true)
    private void infinity_essence$modifyGeneratedSpeed(CallbackInfoReturnable<Float> cir) {
        if (!ModConfigs.enableCreateWaterWheelCompat || !this.infinity_essence$drivenByEssence || this.flowScore == 0) {
            return;
        }
        float sign = Mth.clamp(this.flowScore, -1, 1);
        float vanillaAbsSpeed = 8.0f / Math.max(1, getSize());
        float targetAbsSpeed = infinity_essence$computeTargetAbsSpeed(vanillaAbsSpeed);
        cir.setReturnValue(sign * targetAbsSpeed);
    }

    @Override
    public float calculateAddedStressCapacity() {
        float vanillaPerRpm = super.calculateAddedStressCapacity();
        if (!ModConfigs.enableCreateWaterWheelCompat || !this.infinity_essence$drivenByEssence || this.flowScore == 0) {
            return vanillaPerRpm;
        }
        float vanillaAbsSpeed = 8.0f / Math.max(1, getSize());
        float vanillaTotalStress = vanillaPerRpm * vanillaAbsSpeed;
        float targetTotalStress = infinity_essence$computeTargetTotalStress(vanillaTotalStress);
        float targetAbsSpeed = Math.abs(getGeneratedSpeed());
        float customPerRpm = targetAbsSpeed > 1e-4f ? (targetTotalStress / targetAbsSpeed) : 0.0f;
        this.lastCapacityProvided = customPerRpm;
        return customPerRpm;
    }

    @Inject(method = "write", at = @At("TAIL"))
    private void infinity_essence$writeDrivenState(CompoundTag compound, HolderLookup.Provider registries,
                                                   boolean clientPacket, CallbackInfo ci) {
        compound.putBoolean(INFINITY_ESSENCE$TAG_DRIVEN, this.infinity_essence$drivenByEssence);
    }

    @Inject(method = "read", at = @At("HEAD"))
    private void infinity_essence$readDrivenState(CompoundTag compound, HolderLookup.Provider registries,
                                                  boolean clientPacket, CallbackInfo ci) {
        this.infinity_essence$drivenByEssence = compound.getBoolean(INFINITY_ESSENCE$TAG_DRIVEN);
        this.infinity_essence$lastAppliedSpeed = Float.NaN;
        this.infinity_essence$lastAppliedCapacity = Float.NaN;
    }

    @Unique
    private boolean infinity_essence$detectFlowingEssence() {
        if (this.level == null) {
            return false;
        }
        Set<BlockPos> offsets = getOffsetsToCheck();
        if (offsets == null || offsets.isEmpty()) {
            return false;
        }
        Vec3 wheelPlane = Vec3.atLowerCornerOf(
                new Vec3i(1, 1, 1).subtract(Direction.get(Direction.AxisDirection.POSITIVE, getAxis()).getNormal()));
        for (BlockPos offset : offsets) {
            BlockPos targetPos = offset.offset(this.worldPosition);
            FluidState fluidState = this.level.getFluidState(targetPos);
            if (fluidState.getFluidType() == ModFluids.ESSENCE_FLUID_TYPE.get()) {
                Vec3 flowAtPos = getFlowVectorAtPosition(targetPos).multiply(wheelPlane);
                if (flowAtPos.lengthSqr() > 0.0) {
                    return true;
                }
            }
        }
        return false;
    }

    @Unique
    private float infinity_essence$computeTargetAbsSpeed(float vanillaAbsSpeed) {
        double raw;
        if (ModConfigs.waterWheelSpeedMode == ModConfigs.CreateValueMode.FIXED) {
            raw = getSize() <= 1 ? ModConfigs.smallWaterWheelFixedSpeed : ModConfigs.largeWaterWheelFixedSpeed;
        } else {
            raw = vanillaAbsSpeed * ModConfigs.waterWheelSpeedMultiplier;
        }
        return (float) Mth.clamp(raw, 1.0, 256.0);
    }

    @Unique
    private float infinity_essence$computeTargetTotalStress(float vanillaTotalStress) {
        double raw;
        if (ModConfigs.waterWheelStressMode == ModConfigs.CreateValueMode.FIXED) {
            raw = getSize() <= 1 ? ModConfigs.smallWaterWheelFixedStress : ModConfigs.largeWaterWheelFixedStress;
        } else {
            raw = vanillaTotalStress * ModConfigs.waterWheelStressMultiplier;
        }
        return (float) Math.max(0.0, raw);
    }
}
