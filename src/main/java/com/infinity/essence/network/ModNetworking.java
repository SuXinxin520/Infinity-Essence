package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.MOD)
public class ModNetworking {

    @SubscribeEvent
    public static void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(
                FusedBucketActionPayload.TYPE,
                FusedBucketActionPayload.STREAM_CODEC,
                FusedBucketActionPayload::handleOnServer
        );
        registrar.playToClient(
                OpenEnderWarpScreenPayload.TYPE,
                OpenEnderWarpScreenPayload.STREAM_CODEC,
                OpenEnderWarpScreenPayload::handleOnClient
        );
        registrar.playToServer(
                EnderWarpActionPayload.TYPE,
                EnderWarpActionPayload.STREAM_CODEC,
                EnderWarpActionPayload::handleOnServer
        );
        registrar.playToClient(
                EssenceLoggedBlockSyncPayload.TYPE,
                EssenceLoggedBlockSyncPayload.STREAM_CODEC,
                EssenceLoggedBlockSyncPayload::handleOnClient
        );
        registrar.playToClient(
                EssenceLoggedChunkSyncPayload.TYPE,
                EssenceLoggedChunkSyncPayload.STREAM_CODEC,
                EssenceLoggedChunkSyncPayload::handleOnClient
        );
    }
}
