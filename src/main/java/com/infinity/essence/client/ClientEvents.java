package com.infinity.essence.client;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EssenceVisuals;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3f;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class ClientEvents {

    private static final ResourceLocation STILL_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "block/essence_still");
    private static final ResourceLocation FLOWING_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "block/essence_flow");
    private static final ResourceLocation EMPTY_PROPERTY =
            ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "empty");

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            ItemBlockRenderTypes.setRenderLayer(ModFluids.ESSENCE_SOURCE.get(), RenderType.translucent());
            ItemBlockRenderTypes.setRenderLayer(ModFluids.ESSENCE_FLOWING.get(), RenderType.translucent());
            ItemBlockRenderTypes.setRenderLayer(ModBlocks.ESSENCE_CRYSTAL_BLOCK.get(), RenderType.translucent());

            // Register empty-vessel item property override for Fused & Ultimate buckets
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
    public static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerFluidType(new IClientFluidTypeExtensions() {
            @Override
            public @NotNull ResourceLocation getStillTexture() {
                return STILL_TEXTURE;
            }

            @Override
            public @NotNull ResourceLocation getFlowingTexture() {
                return FLOWING_TEXTURE;
            }

            @Override
            public int getTintColor() {
                return EssenceVisuals.getDefaultFluidTint();
            }

            @Override
            public int getTintColor(FluidState state, BlockAndTintGetter getter, BlockPos pos) {
                return EssenceVisuals.getWorldFluidTint(pos);
            }

            @Override
            public @NotNull Vector3f modifyFogColor(Camera camera, float partialTick, ClientLevel level,
                                                    int renderDistance, float darkenWorldAmount, Vector3f fluidFogColor) {
                return EssenceVisuals.getFogColor();
            }

            @Override
            public void modifyFogRender(Camera camera, FogRenderer.FogMode mode, float renderDistance,
                                        float partialTick, float nearDistance, float farDistance, FogShape shape) {
                RenderSystem.setShaderFogStart(0.25f);
                RenderSystem.setShaderFogEnd(10.0f);
                RenderSystem.setShaderFogShape(FogShape.SPHERE);
            }
        }, ModFluids.ESSENCE_FLUID_TYPE.get());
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
