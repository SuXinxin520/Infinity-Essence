package com.infinity.essence.recipe;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.registry.ModRecipeSerializers;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

public class EssenceBindingRecipe extends CustomRecipe {

    public EssenceBindingRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    public static int effectiveRequiredCount(ItemStack sampleTarget) {
        int base = Math.max(1, ModConfigs.requiredItemCount);
        if (sampleTarget.getMaxStackSize() == 1) {
            return Math.min(base, 8);
        }
        return base;
    }

    public static boolean isTargetAllowed(ItemStack stack) {
        Item item = stack.getItem();
        if (item == Items.AIR) {
            return false;
        }
        if (ModConfigs.preventEssenceRecursion && EssenceCatalog.isOwnModItem(item)) {
            return false;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        if (ModConfigs.isBlacklisted(itemId)) {
            return false;
        }
        if (EssenceEntry.shouldTreatAsPlaceableBlock(item)) {
            Block block = ((BlockItem) item).getBlock();
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
            if (ModConfigs.isBlacklisted(blockId)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        int blankBuckets = 0;
        int occupiedTargetSlots = 0;
        int totalTargetCount = 0;
        Item targetItem = null;
        ItemStack firstTargetStack = ItemStack.EMPTY;

        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(ModItems.BLANK_ESSENCE_BUCKET.get()) && blankBuckets == 0) {
                blankBuckets = 1;
                continue;
            }
            if (!isTargetAllowed(stack)) {
                return false;
            }
            if (targetItem == null) {
                targetItem = stack.getItem();
                firstTargetStack = stack;
            } else if (targetItem != stack.getItem()) {
                return false;
            }
            occupiedTargetSlots++;
            totalTargetCount += stack.getCount();
        }

        if (blankBuckets != 1 || targetItem == null || firstTargetStack.isEmpty()) {
            return false;
        }
        int required = effectiveRequiredCount(firstTargetStack);
        return occupiedTargetSlots >= 1
                && occupiedTargetSlots <= required
                && totalTargetCount >= required;
    }

    @Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        int blankSkipped = 0;
        ItemStack targetStack = ItemStack.EMPTY;
        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.is(ModItems.BLANK_ESSENCE_BUCKET.get()) && blankSkipped == 0) {
                blankSkipped = 1;
                continue;
            }
            targetStack = stack;
            break;
        }
        if (targetStack.isEmpty()) {
            return ItemStack.EMPTY;
        }

        Item item = targetStack.getItem();
        if (EssenceEntry.shouldTreatAsPlaceableBlock(item)) {
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(((BlockItem) item).getBlock());
            CompoundTag blockNbt = extractOptionalBlockEntityNbt(blockId, targetStack);
            return EssenceBucketItem.createBoundBlockBucket(blockId, blockNbt);
        }

        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        CompoundTag itemNbt = extractOptionalItemStackNbt(itemId, targetStack);
        return EssenceBucketItem.createBoundItemBucket(itemId, itemNbt);
    }

    @Nullable
    private static CompoundTag extractOptionalBlockEntityNbt(ResourceLocation blockId, ItemStack blockStack) {
        if (!ModConfigs.shouldPreserveBlockNbt(blockId)) {
            return null;
        }
        CompoundTag beTag = BlockItem.getBlockEntityData(blockStack);
        return (beTag != null && !beTag.isEmpty()) ? beTag.copy() : null;
    }

    @Nullable
    private static CompoundTag extractOptionalItemStackNbt(ResourceLocation itemId, ItemStack itemStack) {
        if (!ModConfigs.shouldPreserveItemNbt(itemId)) {
            return null;
        }
        ItemStack single = itemStack.copyWithCount(1);
        return single.save(new CompoundTag());
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ModRecipeSerializers.ESSENCE_BINDING.get();
    }
}
