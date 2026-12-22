package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.client.ClientPacketHandlers;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;

/**
 * Server -> Client full chunk sync sent on ChunkWatchEvent.Sent whenever a chunk
 * contains at least one Essence-logged vanilla waterloggable block.
 */
public record EssenceLoggedChunkSyncPayload(
        int chunkX,
        int chunkZ,
        Map<BlockPos, EssenceLogEntry> entries
) implements CustomPacketPayload {

    public static final Type<EssenceLoggedChunkSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "essence_logged_chunk_sync"));

    public static final StreamCodec<FriendlyByteBuf, EssenceLoggedChunkSyncPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public EssenceLoggedChunkSyncPayload decode(FriendlyByteBuf buf) {
                    int cx = buf.readInt();
                    int cz = buf.readInt();
                    int size = buf.readVarInt();
                    Map<BlockPos, EssenceLogEntry> map = new HashMap<>(Math.max(1, size));
                    for (int i = 0; i < size; i++) {
                        BlockPos pos = buf.readBlockPos();
                        EssenceLogEntry entry = EssenceLogEntry.readFromBuf(buf);
                        map.put(pos, entry);
                    }
                    return new EssenceLoggedChunkSyncPayload(cx, cz, map);
                }

                @Override
                public void encode(FriendlyByteBuf buf, EssenceLoggedChunkSyncPayload payload) {
                    buf.writeInt(payload.chunkX());
                    buf.writeInt(payload.chunkZ());
                    buf.writeVarInt(payload.entries().size());
                    for (Map.Entry<BlockPos, EssenceLogEntry> e : payload.entries().entrySet()) {
                        buf.writeBlockPos(e.getKey());
                        e.getValue().writeToBuf(buf);
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnClient(EssenceLoggedChunkSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> ClientPacketHandlers.handleEssenceLoggedChunkSync(payload));
    }
}
