package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.item.BlankEssenceBucketItem;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModItems {

    public static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(InfinityEssenceMod.MODID);

    public static final DeferredItem<Item> BLANK_ESSENCE_BUCKET = ITEMS.register("blank_essence_bucket",
            () -> new BlankEssenceBucketItem(ModFluids.ESSENCE_SOURCE.get(), new Item.Properties().stacksTo(1)));

    public static final DeferredItem<Item> ESSENCE_BUCKET = ITEMS.register("essence_bucket",
            () -> new EssenceBucketItem(ModFluids.ESSENCE_SOURCE.get(), new Item.Properties().stacksTo(1)));

    public static final DeferredItem<Item> FUSED_ESSENCE_BUCKET = ITEMS.register("fused_essence_bucket",
            () -> new FusedEssenceBucketItem(
                    ModFluids.ESSENCE_SOURCE.get(),
                    FusedEssenceBucketItem.Tier.FUSED,
                    new Item.Properties().stacksTo(1).rarity(Rarity.RARE)
            ));

    public static final DeferredItem<Item> ULTIMATE_ESSENCE_BUCKET = ITEMS.register("ultimate_essence_bucket",
            () -> new FusedEssenceBucketItem(
                    ModFluids.ESSENCE_SOURCE.get(),
                    FusedEssenceBucketItem.Tier.ULTIMATE_SURVIVAL,
                    new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)
            ));

    public static final DeferredItem<Item> CREATIVE_ULTIMATE_ESSENCE_BUCKET = ITEMS.register("creative_ultimate_essence_bucket",
            () -> new FusedEssenceBucketItem(
                    ModFluids.ESSENCE_SOURCE.get(),
                    FusedEssenceBucketItem.Tier.ULTIMATE_CREATIVE,
                    new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)
            ));

    public static void register(IEventBus eventBus) {
        ITEMS.register(eventBus);
    }
}
