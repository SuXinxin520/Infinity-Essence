package com.infinity.essence.client;

import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.network.EssenceLoggedBlockSyncPacket;
import com.infinity.essence.network.EssenceLoggedChunkSyncPacket;
import com.infinity.essence.network.OpenEnderWarpScreenPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

public final class ClientPacketHandlers {

    private ClientPacketHandlers() {}

    public static void openEnderWarpScreen(OpenEnderWarpScreenPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.setScreen(new EnderWarpScreen(packet));
    }

    public static void handleEssenceLoggedBlockSync(EssenceLoggedBlockSyncPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        EssenceLogManager.applyClientBlockSync(level, packet.pos(), packet.entry());
    }

    public static void handleEssenceLoggedChunkSync(EssenceLoggedChunkSyncPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        EssenceLogManager.applyClientChunkSync(level, packet.chunkX(), packet.chunkZ(), packet.entries());
    }

    public static void markSectionDirty(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.levelRenderer != null) {
            mc.levelRenderer.setSectionDirty(
                    SectionPos.blockToSectionCoord(pos.getX()),
                    SectionPos.blockToSectionCoord(pos.getY()),
                    SectionPos.blockToSectionCoord(pos.getZ())
            );
        }
    }
}
