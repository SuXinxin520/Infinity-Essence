package com.infinity.essence.client;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientEvents {

    private static final ResourceLocation EMPTY_PROPERTY =
            new ResourceLocation(InfinityEssenceMod.MODID, "empty");

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            ItemBlockRenderTypes.setRenderLayer(ModFluids.ESSENCE_SOURCE.get(), RenderType.translucent());
            ItemBlockRenderTypes.setRenderLayer(ModFluids.ESSENCE_FLOWING.get(), RenderType.translucent());
            ItemBlockRenderTypes.setRenderLayer(ModBlocks.ESSENCE_CRYSTAL_BLOCK.get(), RenderType.translucent());

            ItemProperties.register(ModItems.FUSED_ESSENCE_BUCKET.get(), EMPTY_PROPERTY,
                    (stack, level, entity, seed) -> FusedEssenceBucketItem.isEmptyVessel(stack) ? 1.0f : 0.0f);
            ItemProperties.register(ModItems.ULTIMATE_ESSENCE_BUCKET.get(), EMPTY_PROPERTY,
                    (stack, level, entity, seed) -> FusedEssenceBucketItem.isEmptyVessel(stack) ? 1.0f : 0.0f);
            ItemProperties.register(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get(), EMPTY_PROPERTY,
                    (stack, level, entity, seed) -> FusedEssenceBucketItem.isEmptyVessel(stack) ? 1.0f : 0.0f);
        });
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.ESSENCE_CRYSTAL_BE.get(), EssenceCrystalBlockEntityRenderer::new);
    }

    @SubscribeEvent
    public static void onRegisterBlockColors(RegisterColorHandlersEvent.Block event) {
        event.register((state, level, pos, tintIndex) ->
                        pos != null ? EssenceVisuals.getWorldFluidTint(pos) : EssenceVisuals.getDefaultFluidTint(),
                ModBlocks.ESSENCE_CRYSTAL_BLOCK.get());
    }

    @SubscribeEvent
    public static void onRegisterItemColors(RegisterColorHandlersEvent.Item event) {
        event.register((stack, tintIndex) -> tintIndex == 1 ? EssenceVisuals.getBucketFluidTint() : 0xFFFFFFFF,
                ModItems.ESSENCE_BUCKET.get());

        event.register((stack, tintIndex) -> tintIndex == 1 ? EssenceVisuals.getBlankBucketTint() : 0xFFFFFFFF,
                ModItems.BLANK_ESSENCE_BUCKET.get());

        event.register((stack, tintIndex) -> {
            if (tintIndex != 1) return 0xFFFFFFFF;
            return FusedEssenceBucketItem.isEmptyVessel(stack)
                    ? EssenceVisuals.getBlankBucketTint()
                    : EssenceVisuals.getBucketFluidTint();
        }, ModItems.FUSED_ESSENCE_BUCKET.get(),
                ModItems.ULTIMATE_ESSENCE_BUCKET.get(),
                ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get());
    }
}
