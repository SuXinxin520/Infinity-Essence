package com.infinity.essence.recipe;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModRecipeSerializers;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/**
 * Shapeless Crafting Table upgrade recipe:
 * 2x identical-type, identical-level Enchanted Book Essence Buckets -> 1x next-level Enchanted Book Essence Bucket.
 */
public class EnchantedBookEssenceUpgradeRecipe extends CustomRecipe {

    public EnchantedBookEssenceUpgradeRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        if (!ModConfigs.enableEnchantedBookBucketUpgrade) {
            return false;
        }
        ItemStack first = ItemStack.EMPTY;
        ItemStack second = ItemStack.EMPTY;

        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (!EnchantedBookEssenceHelper.isEnchantedBookBucket(stack)) {
                return false;
            }
            if (first.isEmpty()) {
                first = stack;
            } else if (second.isEmpty()) {
                second = stack;
            } else {
                return false;
            }
        }

        if (first.isEmpty() || second.isEmpty()) {
            return false;
        }
        return EnchantedBookEssenceHelper.tryUpgradeBuckets(first, second) != null;
    }

    @Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        if (!ModConfigs.enableEnchantedBookBucketUpgrade) {
            return ItemStack.EMPTY;
        }
        ItemStack first = ItemStack.EMPTY;
        ItemStack second = ItemStack.EMPTY;

        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (first.isEmpty()) {
                first = stack;
            } else if (second.isEmpty()) {
                second = stack;
            } else {
                return ItemStack.EMPTY;
            }
        }

        if (first.isEmpty() || second.isEmpty()) {
            return ItemStack.EMPTY;
        }
        EnchantedBookEssenceHelper.UpgradeResult result =
                EnchantedBookEssenceHelper.tryUpgradeBuckets(first, second);
        return result != null ? result.output() : ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipeSerializers.ENCHANTED_BOOK_ESSENCE_UPGRADE.get();
    }
}
