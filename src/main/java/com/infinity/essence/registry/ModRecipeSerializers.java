package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.recipe.EnchantedBookEssenceUpgradeRecipe;
import com.infinity.essence.recipe.EssenceBindingRecipe;
import com.infinity.essence.recipe.FusedEssenceRecipe;
import com.infinity.essence.recipe.UltimateEssenceRecipe;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModRecipeSerializers {

    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, InfinityEssenceMod.MODID);

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<EssenceBindingRecipe>> ESSENCE_BINDING =
            RECIPE_SERIALIZERS.register("essence_binding",
                    () -> new SimpleCraftingRecipeSerializer<>(EssenceBindingRecipe::new));

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<FusedEssenceRecipe>> ESSENCE_FUSION =
            RECIPE_SERIALIZERS.register("essence_fusion",
                    () -> new SimpleCraftingRecipeSerializer<>(FusedEssenceRecipe::new));

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<UltimateEssenceRecipe>> ULTIMATE_ESSENCE_FUSION =
            RECIPE_SERIALIZERS.register("ultimate_essence_fusion",
                    () -> new SimpleCraftingRecipeSerializer<>(UltimateEssenceRecipe::new));

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<EnchantedBookEssenceUpgradeRecipe>> ENCHANTED_BOOK_ESSENCE_UPGRADE =
            RECIPE_SERIALIZERS.register("enchanted_book_essence_upgrade",
                    () -> new SimpleCraftingRecipeSerializer<>(EnchantedBookEssenceUpgradeRecipe::new));

    public static void register(IEventBus eventBus) {
        RECIPE_SERIALIZERS.register(eventBus);
    }
}
