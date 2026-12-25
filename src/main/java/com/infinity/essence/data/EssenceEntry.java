package com.infinity.essence.data;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.config.ModConfigs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemNameBlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;

/**
 * Represents a single bound target (either a solid placeable Block or a Non-Block Item)
 * stored inside a Fused or Ultimate Essence Bucket.
 */
public record EssenceEntry(
        boolean isBlock,
        ResourceLocation id,
        Optional<CompoundTag> extraNbt
) {
    public static final ResourceLocation CREATIVE_EMPTY_BUCKET_ID =
            new ResourceLocation(InfinityEssenceMod.MODID, "creative_empty_bucket");

    public static EssenceEntry creativeEmptyBucketEntry() {
        return new EssenceEntry(false, CREATIVE_EMPTY_BUCKET_ID, Optional.empty());
    }

    public boolean isCreativeEmptyMode() {
        return !isBlock && CREATIVE_EMPTY_BUCKET_ID.equals(id);
    }
    private static final String TAG_IS_BLOCK = "IsBlock";
    private static final String TAG_ID = "Id";
    private static final String TAG_EXTRA_NBT = "ExtraNbt";

    public static boolean shouldTreatAsPlaceableBlock(Item item) {
        if (!(item instanceof BlockItem blockItem)) {
            return false;
        }
        if (item instanceof ItemNameBlockItem) {
            return false;
        }
        Block block = blockItem.getBlock();
        if (block == Blocks.AIR) {
            return false;
        }
        return block.defaultBlockState().blocksMotion();
    }

    public static EssenceEntry fromItem(Item item, @Nullable CompoundTag extraNbt) {
        if (shouldTreatAsPlaceableBlock(item)) {
            Block block = ((BlockItem) item).getBlock();
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
            Optional<CompoundTag> nbt = (ModConfigs.shouldPreserveBlockNbt(blockId) && extraNbt != null)
                    ? Optional.of(extraNbt.copy())
                    : Optional.empty();
            return new EssenceEntry(true, blockId, nbt);
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        Optional<CompoundTag> nbt = (ModConfigs.shouldPreserveItemNbt(itemId) && extraNbt != null)
                ? Optional.of(extraNbt.copy())
                : Optional.empty();
        return new EssenceEntry(false, itemId, nbt);
    }

    public static EssenceEntry ofBlock(ResourceLocation blockId, @Nullable CompoundTag extraNbt) {
        Optional<CompoundTag> nbt = (ModConfigs.shouldPreserveBlockNbt(blockId) && extraNbt != null)
                ? Optional.of(extraNbt.copy())
                : Optional.empty();
        return new EssenceEntry(true, blockId, nbt);
    }

    public static EssenceEntry ofItem(ResourceLocation itemId, @Nullable CompoundTag extraNbt) {
        Optional<CompoundTag> nbt = (ModConfigs.shouldPreserveItemNbt(itemId) && extraNbt != null)
                ? Optional.of(extraNbt.copy())
                : Optional.empty();
        return new EssenceEntry(false, itemId, nbt);
    }

    public CompoundTag saveToTag() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(TAG_IS_BLOCK, isBlock);
        tag.putString(TAG_ID, id.toString());
        if (extraNbt.isPresent()) {
            tag.put(TAG_EXTRA_NBT, extraNbt.get().copy());
        }
        return tag;
    }

    @Nullable
    public static EssenceEntry loadFromTag(CompoundTag tag) {
        if (!tag.contains(TAG_ID, Tag.TAG_STRING)) {
            return null;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(tag.getString(TAG_ID));
        if (parsed == null) {
            return null;
        }
        boolean isBlk = tag.getBoolean(TAG_IS_BLOCK);
        Optional<CompoundTag> nbt = tag.contains(TAG_EXTRA_NBT, Tag.TAG_COMPOUND)
                ? Optional.of(tag.getCompound(TAG_EXTRA_NBT).copy())
                : Optional.empty();
        return new EssenceEntry(isBlk, parsed, nbt);
    }

    public void writeToBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(isBlock);
        buf.writeResourceLocation(id);
        buf.writeBoolean(extraNbt.isPresent());
        extraNbt.ifPresent(buf::writeNbt);
    }

    public static EssenceEntry readFromBuf(FriendlyByteBuf buf) {
        boolean isBlk = buf.readBoolean();
        ResourceLocation parsed = buf.readResourceLocation();
        Optional<CompoundTag> nbt = buf.readBoolean()
                ? Optional.ofNullable(buf.readNbt())
                : Optional.empty();
        return new EssenceEntry(isBlk, parsed, nbt);
    }

    public ResourceLocation canonicalItemId() {
        if (isCreativeEmptyMode()) {
            return CREATIVE_EMPTY_BUCKET_ID;
        }
        Item item = resolveItem();
        if (item != Items.AIR) {
            return BuiltInRegistries.ITEM.getKey(item);
        }
        return id;
    }

    @Nullable
    public static ResourceLocation resolveCanonicalItemId(@Nullable ResourceLocation blockId,
                                                          @Nullable ResourceLocation itemId) {
        if (blockId != null) {
            Block block = BuiltInRegistries.BLOCK.getOptional(blockId).orElse(Blocks.AIR);
            if (block != Blocks.AIR) {
                Item asItem = block.asItem();
                if (asItem != Items.AIR) {
                    return BuiltInRegistries.ITEM.getKey(asItem);
                }
            }
            return blockId;
        }
        return itemId;
    }

    public boolean sameTarget(EssenceEntry other) {
        if (other == null) return false;
        return this.isBlock == other.isBlock && this.id.equals(other.id)
                && (!isEnchantedBook() || Objects.equals(this.extraNbt, other.extraNbt));
    }

    public boolean isEnchantedBook() {
        return !isBlock && "minecraft".equals(id.getNamespace()) && "enchanted_book".equals(id.getPath());
    }

    public String dedupKey() {
        if (isEnchantedBook() && extraNbt.isPresent()) {
            return canonicalItemId() + "|" + extraNbt.get().toString();
        }
        return canonicalItemId().toString();
    }

    public ItemStack toBoundBucketStack() {
        if (isBlock) {
            return com.infinity.essence.item.EssenceBucketItem.createBoundBlockBucket(id, extraNbtOrNull());
        }
        return com.infinity.essence.item.EssenceBucketItem.createBoundItemBucket(id, extraNbtOrNull());
    }

    public Item resolveItem() {
        if (isCreativeEmptyMode()) {
            return Items.BUCKET;
        }
        if (isBlock) {
            Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.AIR);
            if (block != Blocks.AIR) {
                Item asItem = block.asItem();
                if (asItem != Items.AIR) {
                    return asItem;
                }
            }
        }
        return BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
    }

    public ItemStack toDisplayStack() {
        if (isCreativeEmptyMode()) {
            return new ItemStack(Items.BUCKET, 1);
        }
        if (!isBlock && ModConfigs.shouldPreserveItemNbt(id) && extraNbt.isPresent()) {
            ItemStack restored = ItemStack.of(extraNbt.get());
            if (!restored.isEmpty()) {
                restored.setCount(1);
                return restored;
            }
        }
        Item item = resolveItem();
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, 1);
    }

    public Component getDisplayName() {
        if (isCreativeEmptyMode()) {
            return Component.translatable("item.infinity_essence.creative_empty_mode");
        }
        if (isBlock) {
            Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.AIR);
            if (block != Blocks.AIR) {
                return block.getName();
            }
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
        if (item != Items.AIR) {
            if (isEnchantedBook() && extraNbt.isPresent()) {
                String summary = com.infinity.essence.util.EnchantedBookEssenceHelper.formatEnchantmentSummary(extraNbtOrNull());
                if (summary != null) {
                    return Component.literal(item.getDescription().getString() + " (" + summary + ")");
                }
            }
            return item.getDescription();
        }
        return Component.literal(id.toString());
    }

    @Nullable
    public ResourceLocation blockIdOrNull() {
        return isBlock ? id : null;
    }

    @Nullable
    public ResourceLocation itemIdOrNull() {
        return isBlock ? null : id;
    }

    @Nullable
    public CompoundTag extraNbtOrNull() {
        if (extraNbt.isEmpty()) {
            return null;
        }
        boolean allowed = isBlock ? ModConfigs.shouldPreserveBlockNbt(id) : ModConfigs.shouldPreserveItemNbt(id);
        return allowed ? extraNbt.get().copy() : null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EssenceEntry other)) return false;
        return isBlock == other.isBlock && Objects.equals(id, other.id) && Objects.equals(extraNbt, other.extraNbt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(isBlock, id, extraNbt);
    }
}
