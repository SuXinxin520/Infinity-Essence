package com.simibubi.create.content.kinetics.base;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public class KineticBlockEntity extends SmartBlockEntity {

    protected float lastCapacityProvided;

    public KineticBlockEntity(BlockEntityType<?> typeIn, BlockPos pos, BlockState state) {
        super(typeIn, pos, state);
    }

    public float calculateAddedStressCapacity() {
        return 0.0f;
    }

    public float getGeneratedSpeed() {
        return 0.0f;
    }
}
