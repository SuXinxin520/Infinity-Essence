package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.fluidlog.EssenceLoggedChunkData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;

public class ModAttachments {

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, InfinityEssenceMod.MODID);

    public static final Supplier<AttachmentType<EssenceLoggedChunkData>> ESSENCE_LOGGED =
            ATTACHMENT_TYPES.register("essence_logged",
                    () -> AttachmentType.serializable(EssenceLoggedChunkData::new).build());

    public static void register(IEventBus eventBus) {
        ATTACHMENT_TYPES.register(eventBus);
    }
}
