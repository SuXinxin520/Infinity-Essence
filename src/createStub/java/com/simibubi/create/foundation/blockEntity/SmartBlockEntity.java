package com.simibubi.create.foundation.blockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public abstract class SmartBlockEntity extends BlockEntity {

    public SmartBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    protected void write(CompoundTag compound, HolderLookup.Provider registries, boolean clientPacket) {
    }

    protected void read(CompoundTag compound, HolderLookup.Provider registries, boolean clientPacket) {
    }

    public void sendData() {
    }

    public void notifyUpdate() {
    }
}
