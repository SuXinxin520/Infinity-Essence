package com.simibubi.create.foundation.blockEntity.behaviour;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

public abstract class BlockEntityBehaviour {

    public static <T extends BlockEntityBehaviour> T get(BlockGetter reader, BlockPos pos, BehaviourType<T> type) {
        return null;
    }
}
