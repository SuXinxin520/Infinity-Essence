package com.infinity.essence.client;

import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Renders the encapsulated non-block item floating right at the center of the Essence Crystal Block,
 * rotating continuously clockwise (viewed from above) with a gentle vertical bob.
 */
public class EssenceCrystalBlockEntityRenderer implements BlockEntityRenderer<EssenceCrystalBlockEntity> {

    public EssenceCrystalBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(EssenceCrystalBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        Level level = be.getLevel();
        if (level == null) {
            return;
        }
        ItemStack displayStack = be.createSingleDropStack(level.registryAccess());
        if (displayStack.isEmpty()) {
            return;
        }

        double time = level.getGameTime() + partialTick;
        float bob = (float) Math.sin(time * 0.10) * 0.055f;
        // Negative Y rotation = continuous clockwise spin when viewed from above
        float clockwiseDegrees = (float) (-((time * 2.4) % 360.0));

        poseStack.pushPose();
        poseStack.translate(0.5, 0.5 + bob, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(clockwiseDegrees));
        poseStack.scale(0.62f, 0.62f, 0.62f);

        ItemRenderer itemRenderer = Minecraft.getInstance().getItemRenderer();
        itemRenderer.renderStatic(displayStack, ItemDisplayContext.FIXED, LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, poseStack, bufferSource, level, 0);
        poseStack.popPose();
    }
}
