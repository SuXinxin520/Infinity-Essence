package com.infinity.essence.client;

import com.infinity.essence.network.OpenEnderWarpScreenPayload;
import net.minecraft.client.Minecraft;

/**
 * Client-only packet dispatch bridge so server-side payload classes never reference Screen/Minecraft directly.
 */
public final class ClientPacketHandlers {

    private ClientPacketHandlers() {}

    public static void openEnderWarpScreen(OpenEnderWarpScreenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        mc.setScreen(new EnderWarpScreen(payload));
    }
}
