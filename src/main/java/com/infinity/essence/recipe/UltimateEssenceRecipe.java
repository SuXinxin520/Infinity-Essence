package com.infinity.essence.recipe;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.registry.ModRecipeSerializers;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class UltimateEssenceRecipe extends CustomRecipe {

    public UltimateEssenceRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        int netherStars = 0;
        int fusedBuckets = 0;
        int minPerBucket = Math.max(2, ModConfigs.ultimateMinEntriesPerBucket);
        Set<ResourceLocation> seenCanonicalIds = new HashSet<>();

        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;

            if (stack.is(Items.NETHER_STAR)) {
                netherStars++;
                if (netherStars > 1) return false;
            } else if (stack.getItem() instanceof FusedEssenceBucketItem fused
                    && fused.getTier() == FusedEssenceBucketItem.Tier.FUSED) {
                List<EssenceEntry> entries = FusedEssenceBucketItem.getRawStoredEntries(stack);
                if (entries.size() < minPerBucket) {
                    return false;
                }
                for (EssenceEntry entry : entries) {
                    if (!seenCanonicalIds.add(entry.canonicalItemId())) {
                        return false;
                    }
                }
                fusedBuckets++;
            } else {
                return false;
            }
        }

        return netherStars == 1 && fusedBuckets == 8;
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
