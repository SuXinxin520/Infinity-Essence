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
    }
}
