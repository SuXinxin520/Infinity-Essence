package com.simibubi.create.content.logistics.chute;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public class ChuteBlockEntity extends SmartBlockEntity {

    public ChuteBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public float getItemMotion() {
        return 0.0f;
    }

    public ItemStack getItem() {
        return ItemStack.EMPTY;
    }

    public void setItem(ItemStack stack, float insertionPos) {
    }
}
