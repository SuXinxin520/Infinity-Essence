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
import org.jetbrains.annotations.Nullable;

/**
 * Server -> Client single-position sync when a vanilla waterloggable block becomes
 * Essence-logged or has its Essence removed/scooped.
 */
public record EssenceLoggedBlockSyncPayload(
        BlockPos pos,
        @Nullable EssenceLogEntry entry
) implements CustomPacketPayload {

    public static final Type<EssenceLoggedBlockSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "essence_logged_block_sync"));

    public static final StreamCodec<FriendlyByteBuf, EssenceLoggedBlockSyncPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public EssenceLoggedBlockSyncPayload decode(FriendlyByteBuf buf) {
                    BlockPos pos = buf.readBlockPos();
                    EssenceLogEntry entry = buf.readBoolean() ? EssenceLogEntry.readFromBuf(buf) : null;
                    return new EssenceLoggedBlockSyncPayload(pos, entry);
                }

                @Override
                public void encode(FriendlyByteBuf buf, EssenceLoggedBlockSyncPayload payload) {
                    buf.writeBlockPos(payload.pos());
                    buf.writeBoolean(payload.entry() != null);
                    if (payload.entry() != null) {
                        payload.entry().writeToBuf(buf);
                    }
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnClient(EssenceLoggedBlockSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> ClientPacketHandlers.handleEssenceLoggedBlockSync(payload));
    }
}
