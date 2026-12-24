package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModCreativeTabs {

    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, InfinityEssenceMod.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> ESSENCE_TAB = CREATIVE_MODE_TABS.register("essence_tab",
            () -> CreativeModeTab.builder()
                    // Positioned right after Spawn Eggs (after all vanilla creative tabs)
                    .withTabsBefore(CreativeModeTabs.SPAWN_EGGS)
                    .title(Component.translatable("itemGroup.infinity_essence"))
                    .icon(() -> EssenceBucketItem.createBoundBucket(Blocks.DIAMOND_ORE))
                    .displayItems((parameters, output) -> {
                        output.accept(ModItems.BLANK_ESSENCE_BUCKET.get());

                        // 煤 / 铜 / 铁 / 金 / 钻 / 下界合金 / 绿宝石 / 青金石 / 红石 / 石英 全套原矿
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.COAL_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_COAL_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.COPPER_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_COPPER_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.IRON_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_IRON_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.GOLD_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_GOLD_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.NETHER_GOLD_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DIAMOND_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_DIAMOND_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.ANCIENT_DEBRIS));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.EMERALD_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_EMERALD_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.LAPIS_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_LAPIS_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.REDSTONE_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.DEEPSLATE_REDSTONE_ORE));
                        output.accept(EssenceBucketItem.createBoundBucket(Blocks.NETHER_QUARTZ_ORE));

                        // 终极融合原液桶（生存 / 创造）
                        output.accept(FusedEssenceBucketItem.createPristineUltimateBucket());
                        output.accept(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get());
                    })
                    .build());

    public static void register(IEventBus eventBus) {
        CREATIVE_MODE_TABS.register(eventBus);
    }
}
