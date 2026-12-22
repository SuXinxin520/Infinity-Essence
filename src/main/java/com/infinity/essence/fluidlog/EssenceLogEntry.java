package com.infinity.essence.fluidlog;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.item.EssenceBucketItem;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Immutable data payload for an Essence-logged vanilla waterloggable block.
 * Stores the bound block/item target, optional preserved NBT, and cached SpecialType.
 */
public final class EssenceLogEntry {

    public static final EssenceLogEntry UNBOUND = new EssenceLogEntry(null, null, null);

    private static final String TAG_BLOCK = "Block";
    private static final String TAG_ITEM = "Item";
    private static final String TAG_EXTRA_NBT = "ExtraNbt";

    @Nullable
    private final ResourceLocation boundBlockId;
    @Nullable
    private final ResourceLocation boundItemId;
    @Nullable
    private final CompoundTag boundExtraNbt;
    private final EssenceFluidBlockEntity.SpecialType specialType;

    private EssenceLogEntry(@Nullable ResourceLocation boundBlockId,
                            @Nullable ResourceLocation boundItemId,
                            @Nullable CompoundTag boundExtraNbt) {
        this.boundBlockId = boundBlockId;
        this.boundItemId = boundItemId;
        this.boundExtraNbt = boundExtraNbt != null ? boundExtraNbt.copy() : null;
        this.specialType = EssenceFluidBlockEntity.resolveSpecialType(boundBlockId, boundItemId);
    }

    public static EssenceLogEntry of(@Nullable ResourceLocation boundBlockId,
                                     @Nullable ResourceLocation boundItemId,
                                     @Nullable CompoundTag boundExtraNbt) {
        if (boundBlockId == null && boundItemId == null) {
            return UNBOUND;
        }
        boolean allowNbt = (boundBlockId != null && ModConfigs.shouldPreserveBlockNbt(boundBlockId))
                || (boundItemId != null && ModConfigs.shouldPreserveItemNbt(boundItemId));
        return new EssenceLogEntry(boundBlockId, boundItemId, allowNbt ? boundExtraNbt : null);
    }

    @Nullable
    public ResourceLocation boundBlockId() {
        return boundBlockId;
    }

    @Nullable
    public ResourceLocation boundItemId() {
        return boundItemId;
    }

    @Nullable
    public CompoundTag boundExtraNbt() {
        if (boundExtraNbt == null) {
            return null;
        }
        boolean allowed = (boundBlockId != null && ModConfigs.shouldPreserveBlockNbt(boundBlockId))
                || (boundItemId != null && ModConfigs.shouldPreserveItemNbt(boundItemId));
        return allowed ? boundExtraNbt.copy() : null;
    }

    public EssenceFluidBlockEntity.SpecialType specialType() {
        return specialType;
    }

    public boolean hasBoundTarget() {
        return boundBlockId != null || boundItemId != null;
    }

    public boolean isBoneMealEssence() {
        return specialType == EssenceFluidBlockEntity.SpecialType.BONE_MEAL;
    }

    public boolean isClockEssence() {
        return specialType == EssenceFluidBlockEntity.SpecialType.CLOCK;
    }

    public boolean isEnderPearlEssence() {
        return specialType == EssenceFluidBlockEntity.SpecialType.ENDER_PEARL;
    }

    public ItemStack toBucketStack() {
        if (boundBlockId != null) {
            return EssenceBucketItem.createBoundBlockBucket(boundBlockId, boundExtraNbt());
        }
        if (boundItemId != null) {
            return EssenceBucketItem.createBoundItemBucket(boundItemId, boundExtraNbt());
        }
        return EssenceBucketItem.createUnboundFallback();
    }

    public CompoundTag saveToTag() {
        CompoundTag tag = new CompoundTag();
        if (boundBlockId != null) {
            tag.putString(TAG_BLOCK, boundBlockId.toString());
        }
        if (boundItemId != null) {
            tag.putString(TAG_ITEM, boundItemId.toString());
        }
        CompoundTag nbt = boundExtraNbt();
        if (nbt != null) {
            tag.put(TAG_EXTRA_NBT, nbt);
        }
        return tag;
    }

    public static EssenceLogEntry loadFromTag(CompoundTag tag) {
        ResourceLocation blockId = tag.contains(TAG_BLOCK) ? ResourceLocation.tryParse(tag.getString(TAG_BLOCK)) : null;
        ResourceLocation itemId = tag.contains(TAG_ITEM) ? ResourceLocation.tryParse(tag.getString(TAG_ITEM)) : null;
        CompoundTag extraNbt = tag.contains(TAG_EXTRA_NBT) ? tag.getCompound(TAG_EXTRA_NBT) : null;
        return of(blockId, itemId, extraNbt);
    }

    public void writeToBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(boundBlockId != null);
        if (boundBlockId != null) {
            buf.writeResourceLocation(boundBlockId);
        }
        buf.writeBoolean(boundItemId != null);
        if (boundItemId != null) {
            buf.writeResourceLocation(boundItemId);
        }
    }

    public static EssenceLogEntry readFromBuf(FriendlyByteBuf buf) {
        ResourceLocation blockId = buf.readBoolean() ? buf.readResourceLocation() : null;
        ResourceLocation itemId = buf.readBoolean() ? buf.readResourceLocation() : null;
        return new EssenceLogEntry(blockId, itemId, null);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EssenceLogEntry other)) return false;
        return Objects.equals(boundBlockId, other.boundBlockId)
                && Objects.equals(boundItemId, other.boundItemId)
                && Objects.equals(boundExtraNbt, other.boundExtraNbt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(boundBlockId, boundItemId, boundExtraNbt);
    }
}
