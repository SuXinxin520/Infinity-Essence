package com.infinity.essence.recipe;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModRecipeSerializers;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shapeless recipe: 2 or more bound Essence Buckets (or ordinary Fused Essence Buckets)
 * merge into a single Fused Essence Bucket (deduplicated).
 */
public class FusedEssenceRecipe extends CustomRecipe {

    public FusedEssenceRecipe(CraftingBookCategory category) {
        super(category);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        int bucketCount = 0;
        Map<ResourceLocation, EssenceEntry> merged = new LinkedHashMap<>();

        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(stack)) {
                EssenceEntry entry = toEntry(stack);
                if (entry == null || isBlacklisted(entry)) return false;
                merged.putIfAbsent(entry.canonicalItemId(), entry);
                bucketCount++;
            } else if (stack.getItem() instanceof FusedEssenceBucketItem fused
                    && fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                List<EssenceEntry> stored = FusedEssenceBucketItem.getRawStoredEntries(stack);
                if (stored.isEmpty()) return false;
                for (EssenceEntry entry : stored) {
                    if (!isBlacklisted(entry)) {
                        merged.putIfAbsent(entry.canonicalItemId(), entry);
                    }
                }
                bucketCount++;
            } else {
                return false;
            }
        }

        return bucketCount >= 2 && merged.size() >= 2;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        Map<ResourceLocation, EssenceEntry> merged = new LinkedHashMap<>();
        for (int i = 0; i < input.size(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(stack)) {
                EssenceEntry entry = toEntry(stack);
                if (entry != null && !isBlacklisted(entry)) {
                    merged.putIfAbsent(entry.canonicalItemId(), entry);
                }
            } else if (stack.getItem() instanceof FusedEssenceBucketItem fused
                    && fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                for (EssenceEntry entry : FusedEssenceBucketItem.getRawStoredEntries(stack)) {
                    if (!isBlacklisted(entry)) {
                        merged.putIfAbsent(entry.canonicalItemId(), entry);
                    }
                }
            }
        }

        if (merged.size() < 2) {
            return ItemStack.EMPTY;
        }
        return FusedEssenceBucketItem.createFusedBucket(new ArrayList<>(merged.values()));
    }

    private static boolean isBlacklisted(EssenceEntry entry) {
        return ModConfigs.enableBlacklist
                && (ModConfigs.isBlacklisted(entry.id()) || ModConfigs.isBlacklisted(entry.canonicalItemId()));
    }

    private static EssenceEntry toEntry(ItemStack stack) {
        ResourceLocation blockId = EssenceBucketItem.getBoundBlockId(stack);
        CompoundTag nbt = EssenceBucketItem.getBoundExtraNbt(stack);
        if (blockId != null) {
            return EssenceEntry.ofBlock(blockId, nbt);
        }
        ResourceLocation itemId = EssenceBucketItem.getBoundItemId(stack);
        if (itemId != null) {
            return EssenceEntry.ofItem(itemId, nbt);
        }
        return null;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipeSerializers.ESSENCE_FUSION.get();
    }
}
