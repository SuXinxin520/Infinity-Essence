package com.infinity.essence.recipe;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.registry.ModRecipeSerializers;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shaped 3x3 Survival Ultimate Fused Essence Bucket recipe:
 * - Center slot (1, 1): configurable catalyst item/tag (default minecraft:nether_star).
 * - Surrounding 8 slots: 8 Fused Essence Buckets (or single bound Essence Buckets when
 *   ultimateMinEntriesPerBucket == 1), each containing >= ultimateMinEntriesPerBucket
 *   distinct non-blacklisted entries (default 9), with ZERO duplicates across all 8 buckets!
 */
public class UltimateEssenceRecipe extends CustomRecipe {

    public UltimateEssenceRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        if (input.getWidth() != 3 || input.getHeight() != 3) {
            return false;
        }

        int minPerBucket = Math.max(1, ModConfigs.ultimateMinEntriesPerBucket);
        Set<String> seenKeys = new HashSet<>();

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                ItemStack stack = input.getItem(row * 3 + col);
                if (stack.isEmpty()) {
                    return false;
                }

                if (row == 1 && col == 1) {
                    if (!ModConfigs.matchesUltimateCenterItem(stack)) {
                        return false;
                    }
                    continue;
                }

                if (stack.getItem() instanceof FusedEssenceBucketItem fused
                        && fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                    List<EssenceEntry> entries = FusedEssenceBucketItem.getRawStoredEntries(stack);
                    int validInBucket = 0;
                    for (EssenceEntry entry : entries) {
                        if (isBlacklisted(entry)) {
                            continue;
                        }
                        if (!seenKeys.add(entry.dedupKey())) {
                            return false;
                        }
                        validInBucket++;
                    }
                    if (validInBucket < minPerBucket) {
                        return false;
                    }
                } else if (minPerBucket == 1
                        && stack.getItem() instanceof EssenceBucketItem
                        && EssenceBucketItem.hasBoundTarget(stack)) {
                    EssenceEntry entry = toEntry(stack);
                    if (entry == null || isBlacklisted(entry)) {
                        return false;
                    }
                    if (!seenKeys.add(entry.dedupKey())) {
                        return false;
                    }
                } else {
                    return false;
                }
            }
        }

        return true;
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

    private static boolean isBlacklisted(EssenceEntry entry) {
        return ModConfigs.enableBlacklist
                && (ModConfigs.isBlacklisted(entry.id()) || ModConfigs.isBlacklisted(entry.canonicalItemId()));
    }

    @Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        return new ItemStack(ModItems.ULTIMATE_ESSENCE_BUCKET.get());
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width >= 3 && height >= 3;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipeSerializers.ULTIMATE_ESSENCE_FUSION.get();
    }
}
