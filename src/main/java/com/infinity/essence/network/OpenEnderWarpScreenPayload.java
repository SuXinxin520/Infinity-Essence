package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.client.ClientPacketHandlers;
import com.infinity.essence.data.EssenceWaypointData.WaypointEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Server -> Client payload that opens the Waystone-style Ender Pearl Essence warp screen.
 */
public record OpenEnderWarpScreenPayload(
        UUID currentWaypointId,
        ResourceLocation currentDimension,
        BlockPos currentPos,
        int xpCostLevels,
        boolean allowCrossDimension,
        List<WaypointEntry> waypoints
) implements CustomPacketPayload {

    public static final Type<OpenEnderWarpScreenPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "open_ender_warp"));

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenEnderWarpScreenPayload> STREAM_CODEC =
            StreamCodec.of(OpenEnderWarpScreenPayload::encode, OpenEnderWarpScreenPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, OpenEnderWarpScreenPayload payload) {
        UUIDUtil.STREAM_CODEC.encode(buf, payload.currentWaypointId);
        buf.writeResourceLocation(payload.currentDimension);
        buf.writeBlockPos(payload.currentPos);
        buf.writeVarInt(payload.xpCostLevels);
        buf.writeBoolean(payload.allowCrossDimension);
        buf.writeVarInt(payload.waypoints.size());
        for (WaypointEntry entry : payload.waypoints) {
            UUIDUtil.STREAM_CODEC.encode(buf, entry.id());
            buf.writeResourceLocation(entry.dimension());
            buf.writeBlockPos(entry.pos());
            buf.writeUtf(entry.name(), 64);
        }
    }

    private static OpenEnderWarpScreenPayload decode(RegistryFriendlyByteBuf buf) {
        UUID currentId = UUIDUtil.STREAM_CODEC.decode(buf);
        ResourceLocation currentDim = buf.readResourceLocation();
        BlockPos currentPos = buf.readBlockPos();
        int xpCost = buf.readVarInt();
        boolean crossDim = buf.readBoolean();
        int count = Math.max(0, Math.min(buf.readVarInt(), 4096));
        List<WaypointEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = UUIDUtil.STREAM_CODEC.decode(buf);
            ResourceLocation dim = buf.readResourceLocation();
            BlockPos pos = buf.readBlockPos();
            String name = buf.readUtf(64);
            entries.add(new WaypointEntry(id, dim, pos, name));
        }
        return new OpenEnderWarpScreenPayload(currentId, currentDim, currentPos, xpCost, crossDim, entries);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnClient(OpenEnderWarpScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> ClientPacketHandlers.openEnderWarpScreen(payload));
    }
}
