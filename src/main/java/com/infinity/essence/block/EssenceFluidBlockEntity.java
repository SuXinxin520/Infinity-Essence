package com.infinity.essence.block;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public class EssenceFluidBlockEntity extends BlockEntity {

    private static final String TAG_BOUND_BLOCK = "BoundBlock";
    private static final String TAG_BOUND_ITEM = "BoundItem";
    private static final String TAG_BOUND_EXTRA_NBT = "BoundExtraNbt";

    @Nullable
    private ResourceLocation boundBlockId;

    @Nullable
    private ResourceLocation boundItemId;

    @Nullable
    private CompoundTag boundExtraNbt;

    public EssenceFluidBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ESSENCE_FLUID_BE.get(), pos, state);
    }

    @Nullable
    public ResourceLocation getBoundBlockId() {
        return boundBlockId;
    }

    @Nullable
    public ResourceLocation getBoundItemId() {
        return boundItemId;
    }

    private boolean isNbtAllowedForCurrentTarget() {
        if (boundBlockId != null) {
            return ModConfigs.shouldPreserveBlockNbt(boundBlockId);
        }
        if (boundItemId != null) {
            return ModConfigs.shouldPreserveItemNbt(boundItemId);
        }
        return false;
    }

    @Nullable
    public CompoundTag getBoundExtraNbt() {
        if (!isNbtAllowedForCurrentTarget() || boundExtraNbt == null) {
            return null;
        }
        return boundExtraNbt.copy();
    }

    public void setBoundData(@Nullable ResourceLocation blockId,
                             @Nullable ResourceLocation itemId,
                             @Nullable CompoundTag extraNbt) {
        this.boundBlockId = blockId;
        this.boundItemId = itemId;
        boolean allowNbt = (blockId != null && ModConfigs.shouldPreserveBlockNbt(blockId))
                || (itemId != null && ModConfigs.shouldPreserveItemNbt(itemId));
        this.boundExtraNbt = (allowNbt && extraNbt != null) ? extraNbt.copy() : null;
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public boolean hasBoundTarget() {
        return boundBlockId != null || boundItemId != null;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (boundBlockId != null) {
            tag.putString(TAG_BOUND_BLOCK, boundBlockId.toString());
        }
        if (boundItemId != null) {
            tag.putString(TAG_BOUND_ITEM, boundItemId.toString());
        }
        if (boundExtraNbt != null && isNbtAllowedForCurrentTarget()) {
            tag.put(TAG_BOUND_EXTRA_NBT, boundExtraNbt.copy());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.boundBlockId = tag.contains(TAG_BOUND_BLOCK) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_BLOCK)) : null;
        this.boundItemId = tag.contains(TAG_BOUND_ITEM) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_ITEM)) : null;
        if (tag.contains(TAG_BOUND_EXTRA_NBT) && isNbtAllowedForCurrentTarget()) {
            this.boundExtraNbt = tag.getCompound(TAG_BOUND_EXTRA_NBT).copy();
        } else {
            this.boundExtraNbt = null;
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
