package com.infinity.essence.network;

import com.infinity.essence.client.ClientPacketHandlers;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

public record EssenceLoggedBlockSyncPacket(
        BlockPos pos,
        @Nullable EssenceLogEntry entry
) {
    public static void encode(EssenceLoggedBlockSyncPacket pkt, FriendlyByteBuf buf) {
        buf.writeBlockPos(pkt.pos);
        buf.writeBoolean(pkt.entry != null);
        if (pkt.entry != null) {
            pkt.entry.writeToBuf(buf);
        }
    }

    public static EssenceLoggedBlockSyncPacket decode(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        EssenceLogEntry entry = buf.readBoolean() ? EssenceLogEntry.readFromBuf(buf) : null;
        return new EssenceLoggedBlockSyncPacket(pos, entry);
    }

    public static void handle(EssenceLoggedBlockSyncPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandlers.handleEssenceLoggedBlockSync(pkt)));
        ctx.setPacketHandled(true);
    }
}
