package com.infinity.essence.registry;

import com.infinity.essence.data.EssenceEntry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.20.1 Forge ItemStack NBT tag keys and helpers (equivalent of 1.21.1 ModDataComponents).
 */
public final class ModItemTags {

    public static final String TAG_BOUND_BLOCK = "InfinityBoundBlock";
    public static final String TAG_BOUND_ITEM = "InfinityBoundItem";
    public static final String TAG_BOUND_EXTRA_NBT = "InfinityBoundExtraNbt";

    public static final String TAG_FUSED_ENTRIES = "InfinityFusedEntries";
    public static final String TAG_FUSED_SELECTED = "InfinityFusedSelected";
    public static final String TAG_FUSED_SORT_MODE = "InfinityFusedSortMode";
    public static final String TAG_FUSED_EMPTY = "InfinityFusedEmpty";
    public static final String TAG_FUSED_POURED_IDS = "InfinityFusedPouredIds";
    public static final String TAG_FUSED_FAVORITE_IDS = "InfinityFusedFavoriteIds";
    public static final String TAG_SOUL_BOUND = "InfinitySoulBound";
    public static final String TAG_EMPTY_VOID_MODE = "InfinityEmptyVoidMode";

    private ModItemTags() {}

    @Nullable
    public static ResourceLocation getResourceLocation(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(key, Tag.TAG_STRING)) {
            return null;
        }
        return ResourceLocation.tryParse(tag.getString(key));
    }

    public static void setResourceLocation(ItemStack stack, String key, @Nullable ResourceLocation id) {
        if (id == null) {
            stack.removeTagKey(key);
        } else {
            stack.getOrCreateTag().putString(key, id.toString());
        }
    }

    @Nullable
    public static CompoundTag getCompound(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(key, Tag.TAG_COMPOUND)) {
            return null;
        }
        return tag.getCompound(key).copy();
    }

    public static void setCompound(ItemStack stack, String key, @Nullable CompoundTag value) {
        if (value == null) {
            stack.removeTagKey(key);
        } else {
            stack.getOrCreateTag().put(key, value.copy());
        }
    }

    @Nullable
    public static String getString(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(key, Tag.TAG_STRING)) {
            return null;
        }
        return tag.getString(key);
    }

    public static void setString(ItemStack stack, String key, String value) {
        stack.getOrCreateTag().putString(key, value);
    }

    public static boolean getBoolean(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getBoolean(key);
    }

    public static void setBoolean(ItemStack stack, String key, boolean value) {
        stack.getOrCreateTag().putBoolean(key, value);
    }

    public static boolean hasKey(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(key);
    }

    public static List<ResourceLocation> getIdList(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(key, Tag.TAG_LIST)) {
            return List.of();
        }
        ListTag list = tag.getList(key, Tag.TAG_STRING);
        List<ResourceLocation> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            ResourceLocation id = ResourceLocation.tryParse(list.getString(i));
            if (id != null) {
                out.add(id);
            }
        }
        return out;
    }

    public static void setIdList(ItemStack stack, String key, List<ResourceLocation> ids) {
        ListTag list = new ListTag();
        for (ResourceLocation id : ids) {
            list.add(StringTag.valueOf(id.toString()));
        }
        stack.getOrCreateTag().put(key, list);
    }

    public static List<EssenceEntry> getEntries(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(TAG_FUSED_ENTRIES, Tag.TAG_LIST)) {
            return List.of();
        }
        ListTag list = tag.getList(TAG_FUSED_ENTRIES, Tag.TAG_COMPOUND);
        List<EssenceEntry> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            EssenceEntry e = EssenceEntry.loadFromTag(list.getCompound(i));
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    public static void setEntries(ItemStack stack, List<EssenceEntry> entries) {
        ListTag list = new ListTag();
        for (EssenceEntry e : entries) {
            list.add(e.saveToTag());
        }
        stack.getOrCreateTag().put(TAG_FUSED_ENTRIES, list);
    }

    @Nullable
    public static EssenceEntry getSelected(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(TAG_FUSED_SELECTED, Tag.TAG_COMPOUND)) {
            return null;
        }
        return EssenceEntry.loadFromTag(tag.getCompound(TAG_FUSED_SELECTED));
    }

    public static void setSelected(ItemStack stack, @Nullable EssenceEntry entry) {
        if (entry == null) {
            stack.removeTagKey(TAG_FUSED_SELECTED);
        } else {
            stack.getOrCreateTag().put(TAG_FUSED_SELECTED, entry.saveToTag());
        }
    }
}
