package com.infinity.essence.client;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogHelper;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.network.EnderWarpActionPayload;
import com.infinity.essence.network.FusedBucketActionPayload;
import com.infinity.essence.registry.ModAttachments;
import com.infinity.essence.registry.ModFluids;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.GAME, value = Dist.CLIENT)
public class ClientGameEvents {

    @SubscribeEvent
    public static void onAddSectionGeometry(AddSectionGeometryEvent event) {
        BlockPos origin = event.getSectionOrigin();
        ChunkAccess access = event.getLevel().getChunk(origin.getX() >> 4, origin.getZ() >> 4, ChunkStatus.FULL, false);
        if (!(access instanceof LevelChunk chunk) || !chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return;
        }
        List<BlockPos> positions = chunk.getData(ModAttachments.ESSENCE_LOGGED)
                .snapshotPositionsInSection(origin.getY() >> 4);
        if (positions.isEmpty()) {
            return;
        }

        final List<BlockPos> snapshot = List.copyOf(positions);
        event.addRenderer(context -> {
            BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
            FluidState essenceSource = ModFluids.ESSENCE_SOURCE.get().getSource(false);
            VertexConsumer buffer = context.getOrCreateChunkBuffer(RenderType.translucent());
            for (BlockPos pos : snapshot) {
                BlockState state = context.getRegion().getBlockState(pos);
                if (EssenceLogHelper.canStayEssenceLogged(state)) {
                    dispatcher.renderLiquid(pos, context.getRegion(), buffer, state, essenceSource);
                }
            }
        });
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

        double scrollY = event.getScrollDeltaY();
        if (scrollY == 0.0) {
            return;
        }

        int delta = scrollY > 0.0 ? -1 : 1;
        event.setCanceled(true);
        PacketDistributor.sendToServer(FusedBucketActionPayload.scroll(true, delta));
        mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.25f, 1.35f);
    }

    /**
     * Sneak + Right-Click Air with empty hand while standing in Ender Pearl Essence -> open Warp GUI.
     */
    @SubscribeEvent
    public static void onRightClickEmpty(PlayerInteractEvent.RightClickEmpty event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        tryRequestEnderWarpOpen(event.getEntity());
    }

    /**
     * Sneak + Right-Click Air while holding a non-fused item and standing in Ender Pearl Essence -> open Warp GUI.
     */
    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (!event.getLevel().isClientSide || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack.getItem() instanceof FusedEssenceBucketItem) {
            return; // Keep Fused Bucket's own Sneak+Right-Click Air GUI untouched!
        }
        if (stack.getItem() instanceof EssenceBucketItem
                && EssenceFluidBlockEntity.ENDER_PEARL_ID.equals(EssenceBucketItem.getBoundItemId(stack))) {
            return; // Handled directly by EssenceBucketItem#use on server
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
            PacketDistributor.sendToServer(EnderWarpActionPayload.requestOpen());
            return true;
        }
        return false;
    }

    private static boolean isTouchingEnderPearlEssence(Player player) {
        var level = player.level();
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
}
