package com.infinity.essence.network;

import com.infinity.essence.client.ClientPacketHandlers;
import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public record OpenEnderWarpScreenPacket(
        UUID currentWaypointId,
        ResourceLocation currentDimension,
        BlockPos currentPos,
        int xpCostLevels,
        boolean allowCrossDimension,
        List<WaypointEntry> waypoints
) {
    public static void encode(OpenEnderWarpScreenPacket pkt, FriendlyByteBuf buf) {
        buf.writeUUID(pkt.currentWaypointId);
        buf.writeResourceLocation(pkt.currentDimension);
        buf.writeBlockPos(pkt.currentPos);
        buf.writeVarInt(pkt.xpCostLevels);
        buf.writeBoolean(pkt.allowCrossDimension);
        buf.writeVarInt(pkt.waypoints.size());
        for (WaypointEntry entry : pkt.waypoints) {
            buf.writeUUID(entry.id());
            buf.writeResourceLocation(entry.dimension());
            buf.writeBlockPos(entry.pos());
            buf.writeUtf(entry.name(), 64);
        }
    }

    public static OpenEnderWarpScreenPacket decode(FriendlyByteBuf buf) {
        UUID currentId = buf.readUUID();
        ResourceLocation currentDim = buf.readResourceLocation();
        BlockPos currentPos = buf.readBlockPos();
        int xpCost = buf.readVarInt();
        boolean crossDim = buf.readBoolean();
        int count = Math.max(0, Math.min(buf.readVarInt(), 4096));
        List<WaypointEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = buf.readUUID();
            ResourceLocation dim = buf.readResourceLocation();
            BlockPos pos = buf.readBlockPos();
            String name = buf.readUtf(64);
            entries.add(new WaypointEntry(id, dim, pos, name));
        }
        return new OpenEnderWarpScreenPacket(currentId, currentDim, currentPos, xpCost, crossDim, entries);
    }

    public static void handle(OpenEnderWarpScreenPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandlers.openEnderWarpScreen(pkt)));
        ctx.setPacketHandled(true);
    }
}
