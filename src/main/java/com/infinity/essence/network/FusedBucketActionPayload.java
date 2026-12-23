package com.infinity.essence.network;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.item.FusedEssenceBucketItem;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Optional;

/**
 * Client -> Server payload for interacting with Fused / Ultimate Essence Buckets:
 * - ACTION_SCROLL (0): cycle selection by delta (+/- 1)
 * - ACTION_SELECT (1): directly select a specific entry by (isBlock, id)
 * - ACTION_SORT   (2): update sort mode on the bucket
 */
public record FusedBucketActionPayload(
        boolean mainHand,
        int action,
        int delta,
        boolean targetIsBlock,
        ResourceLocation targetId,
        String sortMode
) implements CustomPacketPayload {

    public static final int ACTION_SCROLL = 0;
    public static final int ACTION_SELECT = 1;
    public static final int ACTION_SORT = 2;
    public static final int ACTION_TOGGLE_FAVORITE = 3;
    public static final int ACTION_TOGGLE_EMPTY_VOID_MODE = 4;

    private static final ResourceLocation EMPTY_ID = ResourceLocation.withDefaultNamespace("air");

    public static final Type<FusedBucketActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(InfinityEssenceMod.MODID, "fused_bucket_action"));

    public static final StreamCodec<ByteBuf, FusedBucketActionPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, FusedBucketActionPayload::mainHand,
            ByteBufCodecs.VAR_INT, FusedBucketActionPayload::action,
            ByteBufCodecs.VAR_INT, FusedBucketActionPayload::delta,
            ByteBufCodecs.BOOL, FusedBucketActionPayload::targetIsBlock,
            ResourceLocation.STREAM_CODEC, FusedBucketActionPayload::targetId,
            ByteBufCodecs.STRING_UTF8, FusedBucketActionPayload::sortMode,
            FusedBucketActionPayload::new
    );

    public static FusedBucketActionPayload scroll(boolean mainHand, int delta) {
        return new FusedBucketActionPayload(mainHand, ACTION_SCROLL, delta, false, EMPTY_ID, "");
    }

    public static FusedBucketActionPayload select(boolean mainHand, EssenceEntry entry) {
        return new FusedBucketActionPayload(mainHand, ACTION_SELECT, 0, entry.isBlock(), entry.id(), "");
    }

    public static FusedBucketActionPayload setSortMode(boolean mainHand, EssenceCatalog.SortMode mode) {
        return new FusedBucketActionPayload(mainHand, ACTION_SORT, 0, false, EMPTY_ID, mode.name());
    }

    public static FusedBucketActionPayload toggleFavorite(boolean mainHand, ResourceLocation canonicalItemId) {
        return new FusedBucketActionPayload(mainHand, ACTION_TOGGLE_FAVORITE, 0, false, canonicalItemId, "");
    }

    public static FusedBucketActionPayload toggleEmptyVoidMode(boolean mainHand) {
        return new FusedBucketActionPayload(mainHand, ACTION_TOGGLE_EMPTY_VOID_MODE, 0, false, EMPTY_ID, "");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(FusedBucketActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            InteractionHand hand = payload.mainHand() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            ItemStack stack = player.getItemInHand(hand);
            if (!(stack.getItem() instanceof FusedEssenceBucketItem fused)) {
                return;
            }

            switch (payload.action()) {
                case ACTION_SCROLL -> {
                    int step = Integer.compare(payload.delta(), 0);
                    if (step != 0) {
                        fused.cycleSelection(stack, step, player, player.registryAccess(), false);
                        player.getInventory().setChanged();
                    }
                }
                case ACTION_SELECT -> {
                    EssenceEntry requested = new EssenceEntry(payload.targetIsBlock(), payload.targetId(), Optional.empty());
                    fused.selectEntry(stack, requested, player, player.registryAccess());
                    player.getInventory().setChanged();
                }
                case ACTION_SORT -> {
                    EssenceCatalog.SortMode mode = EssenceCatalog.SortMode.parseOrDefault(payload.sortMode());
                    if (!fused.supportsAddedOrderSort() && mode == EssenceCatalog.SortMode.ADDED_ORDER) {
                        mode = EssenceCatalog.SortMode.CREATIVE_TAB;
                    }
                    FusedEssenceBucketItem.setSortMode(stack, mode);
                    player.getInventory().setChanged();
                }
                case ACTION_TOGGLE_FAVORITE -> {
                    FusedEssenceBucketItem.toggleFavorite(stack, payload.targetId());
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
    }
}
