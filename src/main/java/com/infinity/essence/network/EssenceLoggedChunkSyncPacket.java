package com.infinity.essence.network;

import com.infinity.essence.client.ClientPacketHandlers;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

public record EssenceLoggedChunkSyncPacket(
        int chunkX,
        int chunkZ,
        Map<BlockPos, EssenceLogEntry> entries
) {
    public static void encode(EssenceLoggedChunkSyncPacket pkt, FriendlyByteBuf buf) {
        buf.writeInt(pkt.chunkX);
        buf.writeInt(pkt.chunkZ);
        buf.writeVarInt(pkt.entries.size());
        for (Map.Entry<BlockPos, EssenceLogEntry> e : pkt.entries.entrySet()) {
            buf.writeBlockPos(e.getKey());
            e.getValue().writeToBuf(buf);
        }
    }

    public static EssenceLoggedChunkSyncPacket decode(FriendlyByteBuf buf) {
        int cx = buf.readInt();
        int cz = buf.readInt();
        int size = buf.readVarInt();
        Map<BlockPos, EssenceLogEntry> map = new HashMap<>(Math.max(1, size));
        for (int i = 0; i < size; i++) {
            BlockPos pos = buf.readBlockPos();
            EssenceLogEntry entry = EssenceLogEntry.readFromBuf(buf);
            map.put(pos, entry);
        }
        return new EssenceLoggedChunkSyncPacket(cx, cz, map);
    }

    public static void handle(EssenceLoggedChunkSyncPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandlers.handleEssenceLoggedChunkSync(pkt)));
        ctx.setPacketHandled(true);
    }
}
