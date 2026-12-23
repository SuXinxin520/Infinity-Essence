package com.infinity.essence.client;

import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Isolated client-only bootstrap so dedicated servers never load client GUI / Minecraft classes.
 */
public final class ClientBootstrap {

    private ClientBootstrap() {}

    public static void init(ModContainer modContainer) {
        // Register NeoForge's built-in localized in-game config screen
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

        // Hook client-only screen opener for Shift + Right-Click Air on Fused / Ultimate buckets
        FusedEssenceBucketItem.setClientScreenOpener(hand ->
                Minecraft.getInstance().setScreen(new FusedEssenceScreen(hand)));

        // Hook client section rebuild callback for instant Essence-logged visual updates
        EssenceLogManager.setClientSectionDirtyCallback(ClientPacketHandlers::markSectionDirty);

        // Provide client-side RegistryAccess for rendering Enchanted Book Essence Bucket names accurately
        EnchantedBookEssenceHelper.setClientRegistryAccessSupplier(() -> {
            Minecraft mc = Minecraft.getInstance();
            return mc.level != null ? mc.level.registryAccess() : null;
        });

        // Trigger instant chunk re-tint on client whenever colorTheme hot-reloads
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
