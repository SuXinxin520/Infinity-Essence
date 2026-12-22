package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;

public final class ModNetworking {

    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(InfinityEssenceMod.MODID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int nextId = 0;

    private ModNetworking() {}

    public static void register() {
        CHANNEL.registerMessage(nextId++, FusedBucketActionPacket.class,
                FusedBucketActionPacket::encode, FusedBucketActionPacket::decode, FusedBucketActionPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(nextId++, OpenEnderWarpScreenPacket.class,
                OpenEnderWarpScreenPacket::encode, OpenEnderWarpScreenPacket::decode, OpenEnderWarpScreenPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextId++, EnderWarpActionPacket.class,
                EnderWarpActionPacket::encode, EnderWarpActionPacket::decode, EnderWarpActionPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(nextId++, EssenceLoggedBlockSyncPacket.class,
                EssenceLoggedBlockSyncPacket::encode, EssenceLoggedBlockSyncPacket::decode, EssenceLoggedBlockSyncPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(nextId++, EssenceLoggedChunkSyncPacket.class,
                EssenceLoggedChunkSyncPacket::encode, EssenceLoggedChunkSyncPacket::decode, EssenceLoggedChunkSyncPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sendToServer(Object packet) {
        CHANNEL.sendToServer(packet);
    }

    public static void sendToPlayer(ServerPlayer player, Object packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendToTrackingChunk(ServerLevel level, ChunkPos chunkPos, Object packet) {
        if (level.hasChunk(chunkPos.x, chunkPos.z)) {
            CHANNEL.send(PacketDistributor.TRACKING_CHUNK.with(() -> level.getChunk(chunkPos.x, chunkPos.z)), packet);
        }
    }
}
