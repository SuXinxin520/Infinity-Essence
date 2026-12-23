package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.recipe.EnchantedBookEssenceUpgradeRecipe;
import com.infinity.essence.recipe.EssenceBindingRecipe;
import com.infinity.essence.recipe.FusedEssenceRecipe;
import com.infinity.essence.recipe.UltimateEssenceRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModRecipeSerializers {

    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, InfinityEssenceMod.MODID);

    public static final RegistryObject<RecipeSerializer<EssenceBindingRecipe>> ESSENCE_BINDING =
            RECIPE_SERIALIZERS.register("essence_binding",
                    () -> new SimpleCraftingRecipeSerializer<>(EssenceBindingRecipe::new));

    public static final RegistryObject<RecipeSerializer<FusedEssenceRecipe>> ESSENCE_FUSION =
            RECIPE_SERIALIZERS.register("essence_fusion",
                    () -> new SimpleCraftingRecipeSerializer<>(FusedEssenceRecipe::new));

    public static final RegistryObject<RecipeSerializer<UltimateEssenceRecipe>> ULTIMATE_ESSENCE_FUSION =
            RECIPE_SERIALIZERS.register("ultimate_essence_fusion",
                    () -> new SimpleCraftingRecipeSerializer<>(UltimateEssenceRecipe::new));

    public static final RegistryObject<RecipeSerializer<EnchantedBookEssenceUpgradeRecipe>> ENCHANTED_BOOK_ESSENCE_UPGRADE =
            RECIPE_SERIALIZERS.register("enchanted_book_essence_upgrade",
                    () -> new SimpleCraftingRecipeSerializer<>(EnchantedBookEssenceUpgradeRecipe::new));

    public static void register(IEventBus eventBus) {
        RECIPE_SERIALIZERS.register(eventBus);
    }
}
