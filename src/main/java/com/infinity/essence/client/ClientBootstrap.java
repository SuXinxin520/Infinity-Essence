package com.infinity.essence.client;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.FusedEssenceBucketItem;
import net.minecraft.client.Minecraft;

public final class ClientBootstrap {

    private ClientBootstrap() {}

    public static void init() {
        FusedEssenceBucketItem.setClientScreenOpener(hand ->
                Minecraft.getInstance().setScreen(new FusedEssenceScreen(hand)));

        EssenceLogManager.setClientSectionDirtyCallback(ClientPacketHandlers::markSectionDirty);

        ModConfigs.setClientVisualRefreshCallback(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.levelRenderer != null) {
                    mc.levelRenderer.allChanged();
                }
            });
        });
    }
}
