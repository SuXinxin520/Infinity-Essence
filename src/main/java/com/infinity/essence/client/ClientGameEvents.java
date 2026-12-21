package com.infinity.essence.client;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.network.FusedBucketActionPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.GAME, value = Dist.CLIENT)
public class ClientGameEvents {

    @SubscribeEvent
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.player.isShiftKeyDown()) {
            return;
        }
        if (!(mc.player.getMainHandItem().getItem() instanceof FusedEssenceBucketItem)) {
            return;
        }

        double scrollY = event.getScrollDeltaY();
        if (scrollY == 0.0) {
            return;
        }

        int delta = scrollY > 0.0 ? -1 : 1;
        event.setCanceled(true);
        PacketDistributor.sendToServer(FusedBucketActionPayload.scroll(true, delta));
        mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.25f, 1.35f);
    }
}
