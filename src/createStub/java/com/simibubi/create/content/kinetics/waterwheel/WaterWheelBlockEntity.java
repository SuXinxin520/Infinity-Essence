package com.simibubi.create.content.kinetics.waterwheel;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.Set;

public class WaterWheelBlockEntity extends GeneratingKineticBlockEntity {

    public int flowScore;

    public WaterWheelBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    protected int getSize() {
        return 1;
    }

    protected Direction.Axis getAxis() {
        return Direction.Axis.X;
    }

    protected Set<BlockPos> getOffsetsToCheck() {
        return Collections.emptySet();
    }

    public Vec3 getFlowVectorAtPosition(BlockPos pos) {
        return Vec3.ZERO;
    }

    public void determineAndApplyFlowScore() {
    }

    @Override
    public float getGeneratedSpeed() {
        return 0.0f;
    }

    @Override
    protected void read(CompoundTag compound, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(compound, registries, clientPacket);
    }

    @Override
    public void write(CompoundTag compound, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(compound, registries, clientPacket);
    }
}
