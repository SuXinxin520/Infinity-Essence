package com.simibubi.create.content.kinetics.belt.behaviour;

import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;

public class DirectBeltInputBehaviour extends BlockEntityBehaviour {

    public static final BehaviourType<DirectBeltInputBehaviour> TYPE = new BehaviourType<>();

    public ItemStack handleInsertion(ItemStack stack, Direction side, boolean simulate) {
        return stack;
    }
}
