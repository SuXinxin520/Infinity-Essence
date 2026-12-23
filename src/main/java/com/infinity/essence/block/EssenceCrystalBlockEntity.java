package com.infinity.essence.block;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores the non-block item encapsulated inside an Essence Crystal Block.
 */
public class EssenceCrystalBlockEntity extends BlockEntity {

    private static final String TAG_BOUND_ITEM = "BoundItem";
    private static final String TAG_BOUND_EXTRA_NBT = "BoundExtraNbt";

    @Nullable
    private ResourceLocation boundItemId;

    @Nullable
    private CompoundTag boundExtraNbt;

    public EssenceCrystalBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ESSENCE_CRYSTAL_BE.get(), pos, state);
    }

    @Nullable
    public ResourceLocation getBoundItemId() {
        return boundItemId;
    }

    @Nullable
    public CompoundTag getBoundExtraNbt() {
        if (!ModConfigs.shouldPreserveItemNbt(boundItemId) || boundExtraNbt == null) {
            return null;
        }
        return boundExtraNbt.copy();
    }

    public void setBoundItem(@Nullable ResourceLocation itemId, @Nullable CompoundTag extraNbt) {
        this.boundItemId = itemId;
        this.boundExtraNbt = (ModConfigs.shouldPreserveItemNbt(itemId) && extraNbt != null) ? extraNbt.copy() : null;
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    public ItemStack createSingleDropStack(HolderLookup.Provider registries) {
        if (ModConfigs.shouldPreserveItemNbt(boundItemId) && boundExtraNbt != null) {
            ItemStack restored = ItemStack.parseOptional(registries, boundExtraNbt);
            if (!restored.isEmpty()) {
                restored.setCount(1);
                return restored;
            }
        }
        if (boundItemId == null) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(boundItemId).orElse(Items.AIR);
        if (item == Items.AIR) {
            return ItemStack.EMPTY;
        }
        return new ItemStack(item, 1);
    }

    /**
     * Splits (singleDrop * nonBlockOutputMultiplier) cleanly into max-stack-sized ItemStacks.
     */
    public List<ItemStack> createMultipliedDrops(HolderLookup.Provider registries) {
        int multiplier = ModConfigs.nonBlockOutputMultiplier;
        if (multiplier <= 0) {
            return List.of();
        }
        ItemStack single = createSingleDropStack(registries);
        if (single.isEmpty()) {
            return List.of();
        }
        return splitIntoStacks(single, multiplier);
    }

    public static List<ItemStack> splitIntoStacks(ItemStack template, int totalCount) {
        if (template.isEmpty() || totalCount <= 0) {
            return List.of();
        }
        int maxStack = Math.max(1, template.getMaxStackSize());
        List<ItemStack> result = new ArrayList<>();
        int remaining = totalCount;
        while (remaining > 0) {
            int chunk = Math.min(remaining, maxStack);
            result.add(template.copyWithCount(chunk));
            remaining -= chunk;
        }
        return result;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (boundItemId != null) {
            tag.putString(TAG_BOUND_ITEM, boundItemId.toString());
        }
        if (boundExtraNbt != null && ModConfigs.shouldPreserveItemNbt(boundItemId)) {
            tag.put(TAG_BOUND_EXTRA_NBT, boundExtraNbt.copy());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.boundItemId = tag.contains(TAG_BOUND_ITEM) ? ResourceLocation.tryParse(tag.getString(TAG_BOUND_ITEM)) : null;
        if (tag.contains(TAG_BOUND_EXTRA_NBT) && ModConfigs.shouldPreserveItemNbt(boundItemId)) {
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
