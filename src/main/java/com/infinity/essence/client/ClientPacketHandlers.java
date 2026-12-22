package com.infinity.essence.client;

import com.infinity.essence.fluidlog.EssenceLoggedChunkData;
import com.infinity.essence.network.EssenceLoggedBlockSyncPayload;
import com.infinity.essence.network.EssenceLoggedChunkSyncPayload;
import com.infinity.essence.network.OpenEnderWarpScreenPayload;
import com.infinity.essence.registry.ModAttachments;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.HashSet;
import java.util.Set;

/**
 * Client-only packet dispatch bridge so server-side payload classes never reference Screen/Minecraft directly.
 */
public final class ClientPacketHandlers {

    private ClientPacketHandlers() {}

    public static void openEnderWarpScreen(OpenEnderWarpScreenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        mc.setScreen(new EnderWarpScreen(payload));
    }

    public static void handleEssenceLoggedBlockSync(EssenceLoggedBlockSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        BlockPos pos = payload.pos();
        ChunkAccess access = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
        if (!(access instanceof LevelChunk chunk)) {
            return;
        }
        if (payload.entry() != null) {
            chunk.getData(ModAttachments.ESSENCE_LOGGED).put(pos, payload.entry());
        } else if (chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            chunk.getData(ModAttachments.ESSENCE_LOGGED).remove(pos);
        }
        level.getChunkSource().getLightEngine().checkBlock(pos);
        markSectionDirty(pos);
    }

    public static void handleEssenceLoggedChunkSync(EssenceLoggedChunkSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        ChunkAccess access = level.getChunk(payload.chunkX(), payload.chunkZ(), ChunkStatus.FULL, false);
        if (!(access instanceof LevelChunk chunk)) {
            return;
        }
        EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
        data.replaceAll(payload.entries());

        Set<Integer> dirtySections = new HashSet<>();
        for (BlockPos pos : payload.entries().keySet()) {
            level.getChunkSource().getLightEngine().checkBlock(pos);
            dirtySections.add(SectionPos.blockToSectionCoord(pos.getY()));
        }
        for (int sy : dirtySections) {
            mc.levelRenderer.setSectionDirty(payload.chunkX(), sy, payload.chunkZ());
        }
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
