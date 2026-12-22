package com.infinity.essence.client;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogHelper;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.network.EnderWarpActionPacket;
import com.infinity.essence.network.FusedBucketActionPacket;
import com.infinity.essence.network.ModNetworking;
import com.infinity.essence.registry.ModFluids;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.List;

@Mod.EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public class ClientGameEvents {

    /**
     * Renders translucent shimmering Essence inside Essence-logged vanilla waterloggable blocks.
     * Using RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS ensures 100% compatibility
     * across Vanilla, Embeddium, Rubidium, Oculus, and OptiFine.
     */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        List<BlockPos> positions = EssenceLogManager.snapshotAllClientPositions();
        if (positions.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            return;
        }

        Vec3 camPos = event.getCamera().getPosition();
        double maxDistSqr = Math.pow(mc.options.getEffectiveRenderDistance() * 16.0 + 16.0, 2);
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer translucent = buffers.getBuffer(RenderType.translucent());
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        FluidState essenceSource = ModFluids.ESSENCE_SOURCE.get().getSource(false);

        boolean renderedAny = false;
        for (BlockPos pos : positions) {
            double dx = (pos.getX() + 0.5) - camPos.x;
            double dy = (pos.getY() + 0.5) - camPos.y;
            double dz = (pos.getZ() + 0.5) - camPos.z;
            if (dx * dx + dy * dy + dz * dz > maxDistSqr) {
                continue;
            }
            if (!level.isLoaded(pos)) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (!EssenceLogHelper.canStayEssenceLogged(state)) {
                continue;
            }

            // LiquidBlockRenderer writes section-relative coordinates (pos & 15)
            float ox = (float) ((pos.getX() & ~15) - camPos.x);
            float oy = (float) ((pos.getY() & ~15) - camPos.y);
            float oz = (float) ((pos.getZ() & ~15) - camPos.z);

            poseStack.pushPose();
            poseStack.translate(ox, oy, oz);
            Matrix4f poseMatrix = poseStack.last().pose();
            dispatcher.renderLiquid(pos, level, new TransformingVertexConsumer(translucent, poseMatrix), state, essenceSource);
            poseStack.popPose();
            renderedAny = true;
        }

        if (renderedAny) {
            buffers.endBatch(RenderType.translucent());
        }
    }

    @SubscribeEvent
    public static void onClientChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            EssenceLogManager.removeClientChunk(event.getChunk().getPos().x, event.getChunk().getPos().z);
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        EssenceLogManager.clearClientCache();
    }

    @SubscribeEvent
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.player.isShiftKeyDown()) {
            return;
        }
        if (!(mc.player.getMainHandItem().getItem() instanceof FusedEssenceBucketItem)) {
            return;
        }

        double scrollY = event.getScrollDelta();
        if (scrollY == 0.0) {
            return;
        }

        int delta = scrollY > 0.0 ? -1 : 1;
        event.setCanceled(true);
        ModNetworking.sendToServer(FusedBucketActionPacket.scroll(true, delta));
        mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.25f, 1.35f);
    }

    @SubscribeEvent
    public static void onRightClickEmpty(PlayerInteractEvent.RightClickEmpty event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        tryRequestEnderWarpOpen(event.getEntity());
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!event.getLevel().isClientSide || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack.getItem() instanceof FusedEssenceBucketItem) {
            return;
        }
        if (stack.getItem() instanceof EssenceBucketItem
                && EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(EssenceBucketItem.getBoundItemId(stack))) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) {
            return;
        }
        if (tryRequestEnderWarpOpen(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    private static boolean tryRequestEnderWarpOpen(Player player) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || player != mc.player || !player.isShiftKeyDown()) {
            return false;
        }
        if (!ModConfigs.enableEnderPearlEssenceEffect) {
            return false;
        }
        if (isTouchingEnderPearlEssence(player)) {
            ModNetworking.sendToServer(EnderWarpActionPacket.requestOpen());
            return true;
        }
        return false;
    }

    private static boolean isTouchingEnderPearlEssence(Player player) {
        Level level = player.level();
        AABB box = player.getBoundingBox().inflate(0.2);
        int minX = (int) Math.floor(box.minX);
        int maxX = (int) Math.floor(box.maxX);
        int minY = (int) Math.floor(box.minY);
        int maxY = (int) Math.floor(box.maxY);
        int minZ = (int) Math.floor(box.minZ);
        int maxZ = (int) Math.floor(box.maxZ);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (level.getBlockEntity(p) instanceof EssenceFluidBlockEntity be && be.isEnderPearlEssence()) {
                        return true;
                    }
                    EssenceLogEntry logged = EssenceLogManager.getEntry(level, p);
                    if (logged != null && logged.isEnderPearlEssence()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static final class TransformingVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final Matrix4f pose;

        TransformingVertexConsumer(VertexConsumer delegate, Matrix4f pose) {
            this.delegate = delegate;
            this.pose = pose;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            delegate.vertex(pose, (float) x, (float) y, (float) z);
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            delegate.color(r, g, b, a);
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            delegate.uv(u, v);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            delegate.overlayCoords(u, v);
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            delegate.uv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            delegate.normal(x, y, z);
            return this;
        }

        @Override
        public void endVertex() {
            delegate.endVertex();
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            delegate.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }
    }
}
