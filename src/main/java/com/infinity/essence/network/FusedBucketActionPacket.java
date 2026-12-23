package com.infinity.essence.network;

import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.FusedEssenceBucketItem;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.Optional;
import java.util.function.Supplier;

public record FusedBucketActionPacket(
        boolean mainHand,
        int action,
        int delta,
        boolean targetIsBlock,
        ResourceLocation targetId,
        String sortMode
) {
    public static final int ACTION_SCROLL = 0;
    public static final int ACTION_SELECT = 1;
    public static final int ACTION_SORT = 2;
    public static final int ACTION_TOGGLE_FAVORITE = 3;
    public static final int ACTION_TOGGLE_EMPTY_VOID_MODE = 4;

    private static final ResourceLocation EMPTY_ID = new ResourceLocation("minecraft", "air");

    public static FusedBucketActionPacket scroll(boolean mainHand, int delta) {
        return new FusedBucketActionPacket(mainHand, ACTION_SCROLL, delta, false, EMPTY_ID, "");
    }

    public static FusedBucketActionPacket select(boolean mainHand, EssenceEntry entry) {
        return new FusedBucketActionPacket(mainHand, ACTION_SELECT, 0, entry.isBlock(), entry.id(), "");
    }

    public static FusedBucketActionPacket setSortMode(boolean mainHand, EssenceCatalog.SortMode mode) {
        return new FusedBucketActionPacket(mainHand, ACTION_SORT, 0, false, EMPTY_ID, mode.name());
    }

    public static FusedBucketActionPacket toggleFavorite(boolean mainHand, ResourceLocation canonicalItemId) {
        return new FusedBucketActionPacket(mainHand, ACTION_TOGGLE_FAVORITE, 0, false, canonicalItemId, "");
    }

    public static FusedBucketActionPacket toggleEmptyVoidMode(boolean mainHand) {
        return new FusedBucketActionPacket(mainHand, ACTION_TOGGLE_EMPTY_VOID_MODE, 0, false, EMPTY_ID, "");
    }

    public static void encode(FusedBucketActionPacket pkt, FriendlyByteBuf buf) {
        buf.writeBoolean(pkt.mainHand);
        buf.writeVarInt(pkt.action);
        buf.writeVarInt(pkt.delta);
        buf.writeBoolean(pkt.targetIsBlock);
        buf.writeResourceLocation(pkt.targetId);
        buf.writeUtf(pkt.sortMode, 64);
    }

    public static FusedBucketActionPacket decode(FriendlyByteBuf buf) {
        return new FusedBucketActionPacket(
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readResourceLocation(),
                buf.readUtf(64)
        );
    }

    public static void handle(FusedBucketActionPacket pkt, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;

            InteractionHand hand = pkt.mainHand ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            ItemStack stack = player.getItemInHand(hand);
            if (!(stack.getItem() instanceof FusedEssenceBucketItem fused)) return;

            switch (pkt.action) {
                case ACTION_SCROLL -> {
                    int step = Integer.compare(pkt.delta, 0);
                    if (step != 0) {
                        fused.cycleSelection(stack, step, player, player.level().registryAccess(), false);
                        player.getInventory().setChanged();
                    }
                }
                case ACTION_SELECT -> {
                    EssenceEntry requested = new EssenceEntry(pkt.targetIsBlock, pkt.targetId, Optional.empty());
                    fused.selectEntry(stack, requested, player, player.level().registryAccess());
                    player.getInventory().setChanged();
                }
                case ACTION_SORT -> {
                    EssenceCatalog.SortMode mode = EssenceCatalog.SortMode.parseOrDefault(pkt.sortMode);
                    if (!fused.supportsAddedOrderSort() && mode == EssenceCatalog.SortMode.ADDED_ORDER) {
                        mode = EssenceCatalog.SortMode.CREATIVE_TAB;
                    }
                    FusedEssenceBucketItem.setSortMode(stack, mode);
                    player.getInventory().setChanged();
                }
                case ACTION_TOGGLE_FAVORITE -> {
                    FusedEssenceBucketItem.toggleFavorite(stack, pkt.targetId);
                    player.getInventory().setChanged();
                }
                case ACTION_TOGGLE_EMPTY_VOID_MODE -> {
                    if (FusedEssenceBucketItem.isSoulBound(stack)) {
                        FusedEssenceBucketItem.toggleEmptyVoidMode(stack);
                        player.getInventory().setChanged();
                    }
                }
                default -> {}
            }
        });
        ctx.setPacketHandled(true);
    }
}
