package com.infinity.essence.item;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceCatalog;
import com.infinity.essence.data.EssenceCatalog.SortMode;
import com.infinity.essence.data.EssenceEntry;
import com.infinity.essence.data.EssenceWorldState;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModDataComponents;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.util.EssenceVisuals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

public class FusedEssenceBucketItem extends BucketItem {

    public enum Tier {
        FUSED,
        ULTIMATE_SURVIVAL,
        ULTIMATE_CREATIVE
    }

    private static final ResourceLocation VANILLA_BUCKET_ID = ResourceLocation.withDefaultNamespace("bucket");

    private static volatile Consumer<InteractionHand> clientScreenOpener;

    private final Tier tier;

    public FusedEssenceBucketItem(Fluid fluid, Tier tier, Properties properties) {
        super(fluid, properties);
        this.tier = tier;
    }

    public static void setClientScreenOpener(Consumer<InteractionHand> opener) {
        clientScreenOpener = opener;
    }

    public Tier getTier() {
        return tier;
    }

    public boolean supportsAddedOrderSort() {
        return tier == Tier.FUSED;
    }

    public boolean isCreativeEmptyBucketEntry(@Nullable EssenceEntry entry) {
        return tier == Tier.ULTIMATE_CREATIVE
                && entry != null
                && entry.isCreativeEmptyMode();
    }

    public static ItemStack createFusedBucket(List<EssenceEntry> entries) {
        ItemStack stack = new ItemStack(ModItems.FUSED_ESSENCE_BUCKET.get());
        List<EssenceEntry> copy = List.copyOf(entries);
        stack.set(ModDataComponents.FUSED_ENTRIES.get(), copy);
        stack.set(ModDataComponents.FUSED_SORT_MODE.get(), SortMode.CREATIVE_TAB.name());
        stack.set(ModDataComponents.FUSED_EMPTY.get(), false);
        if (!copy.isEmpty()) {
            List<EssenceEntry> sorted = EssenceCatalog.sortEntries(copy, SortMode.CREATIVE_TAB, null);
            stack.set(ModDataComponents.FUSED_SELECTED.get(), sorted.get(0));
        }
        return stack;
    }

    public static ItemStack createSoulBoundCreativeUltimate() {
        ItemStack stack = new ItemStack(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get());
        stack.set(ModDataComponents.SOUL_BOUND.get(), true);
        stack.set(ModDataComponents.EMPTY_VOID_MODE.get(), false);
        return stack;
    }

    public static boolean isSoulBound(ItemStack stack) {
        return stack.getItem() instanceof FusedEssenceBucketItem fused
                && fused.tier == Tier.ULTIMATE_CREATIVE
                && Boolean.TRUE.equals(stack.get(ModDataComponents.SOUL_BOUND.get()));
    }

    public static boolean isEmptyVoidMode(ItemStack stack) {
        return isSoulBound(stack) && Boolean.TRUE.equals(stack.get(ModDataComponents.EMPTY_VOID_MODE.get()));
    }

    public static boolean toggleEmptyVoidMode(ItemStack stack) {
        if (!isSoulBound(stack)) {
            return false;
        }
        boolean next = !isEmptyVoidMode(stack);
        stack.set(ModDataComponents.EMPTY_VOID_MODE.get(), next);
        return next;
    }

    public static boolean isEmptyVessel(ItemStack stack) {
        if (stack.getItem() instanceof FusedEssenceBucketItem fused && fused.tier == Tier.ULTIMATE_CREATIVE) {
            return false; // Creative Ultimate Bucket pours infinitely and never becomes empty
        }
        return Boolean.TRUE.equals(stack.get(ModDataComponents.FUSED_EMPTY.get()));
    }

    public static Set<ResourceLocation> getPouredIds(ItemStack stack) {
        List<ResourceLocation> list = stack.get(ModDataComponents.FUSED_POURED_IDS.get());
        return list == null || list.isEmpty() ? Set.of() : new HashSet<>(list);
    }

    public static void markPoured(ItemStack stack, EssenceEntry entry) {
        ResourceLocation canonical = entry.canonicalItemId();
        List<ResourceLocation> existing = stack.get(ModDataComponents.FUSED_POURED_IDS.get());
        if (existing != null && existing.contains(canonical)) {
            return;
        }
        List<ResourceLocation> updated = new ArrayList<>(existing != null ? existing : List.of());
        updated.add(canonical);
        stack.set(ModDataComponents.FUSED_POURED_IDS.get(), List.copyOf(updated));
    }

    public static void unmarkPoured(ItemStack stack, @Nullable ResourceLocation canonicalId) {
        if (canonicalId == null) {
            return;
        }
        List<ResourceLocation> existing = stack.get(ModDataComponents.FUSED_POURED_IDS.get());
        if (existing == null || !existing.contains(canonicalId)) {
            return;
        }
        List<ResourceLocation> updated = new ArrayList<>(existing);
        updated.remove(canonicalId);
        if (updated.isEmpty()) {
            stack.remove(ModDataComponents.FUSED_POURED_IDS.get());
        } else {
            stack.set(ModDataComponents.FUSED_POURED_IDS.get(), List.copyOf(updated));
        }
    }

    @Nullable
    private static ResourceLocation resolveSourceCanonicalId(Level level, BlockPos pos) {
        EssenceLogEntry logged = EssenceLogManager.getEntry(level, pos);
        if (logged != null && logged.hasBoundTarget()) {
            return EssenceEntry.resolveCanonicalItemId(logged.boundBlockId(), logged.boundItemId());
        }
        if (level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.hasBoundTarget()) {
            return EssenceEntry.resolveCanonicalItemId(be.getBoundBlockId(), be.getBoundItemId());
        }
        return null;
    }

    private static Set<ResourceLocation> getDefaultFavoriteIds(ItemStack stack) {
        if (stack.getItem() instanceof FusedEssenceBucketItem fused && fused.tier == Tier.ULTIMATE_CREATIVE) {
            LinkedHashSet<ResourceLocation> defaults = new LinkedHashSet<>();
            defaults.add(EssenceEntry.CREATIVE_EMPTY_BUCKET_ID);
            defaults.add(BuiltInRegistries.ITEM.getKey(ModItems.BLANK_ESSENCE_BUCKET.get()));
            defaults.add(BuiltInRegistries.ITEM.getKey(ModItems.ULTIMATE_ESSENCE_BUCKET.get()));
            defaults.add(BuiltInRegistries.ITEM.getKey(ModItems.CREATIVE_ULTIMATE_ESSENCE_BUCKET.get()));
            return defaults;
        }
        return Set.of();
    }

    public static Set<ResourceLocation> getFavoriteIds(ItemStack stack) {
        List<ResourceLocation> list = stack.get(ModDataComponents.FUSED_FAVORITE_IDS.get());
        if (list == null) {
            return getDefaultFavoriteIds(stack);
        }
        return list.isEmpty() ? Set.of() : new LinkedHashSet<>(list);
    }

    public static boolean toggleFavorite(ItemStack stack, ResourceLocation canonicalItemId) {
        List<ResourceLocation> updated = new ArrayList<>(getFavoriteIds(stack));
        boolean nowFavorite;
        if (updated.contains(canonicalItemId)) {
            updated.remove(canonicalItemId);
            nowFavorite = false;
        } else {
            updated.add(canonicalItemId);
            nowFavorite = true;
        }
        stack.set(ModDataComponents.FUSED_FAVORITE_IDS.get(), List.copyOf(updated));
        return nowFavorite;
    }

    public static SortMode getSortMode(ItemStack stack) {
        SortMode mode = SortMode.parseOrDefault(stack.get(ModDataComponents.FUSED_SORT_MODE.get()));
        if (stack.getItem() instanceof FusedEssenceBucketItem fused && !fused.supportsAddedOrderSort() && mode == SortMode.ADDED_ORDER) {
            return SortMode.CREATIVE_TAB;
        }
        return mode;
    }

    public static void setSortMode(ItemStack stack, SortMode mode) {
        stack.set(ModDataComponents.FUSED_SORT_MODE.get(), mode.name());
    }

    public static List<EssenceEntry> getRawStoredEntries(ItemStack stack) {
        List<EssenceEntry> list = stack.get(ModDataComponents.FUSED_ENTRIES.get());
        return list != null ? list : List.of();
    }

    public static void setStoredEntries(ItemStack stack, List<EssenceEntry> entries, @Nullable HolderLookup.Provider registries) {
        List<EssenceEntry> copy = List.copyOf(entries);
        stack.set(ModDataComponents.FUSED_ENTRIES.get(), copy);
        if (copy.isEmpty()) {
            stack.remove(ModDataComponents.FUSED_SELECTED.get());
            return;
        }
        if (stack.getItem() instanceof FusedEssenceBucketItem fused) {
            List<EssenceEntry> ordered = fused.getOrderedEntries(stack, registries);
            if (!ordered.isEmpty()) {
                EssenceEntry cur = stack.get(ModDataComponents.FUSED_SELECTED.get());
                boolean stillValid = false;
                if (cur != null) {
                    for (EssenceEntry e : ordered) {
                        if (e.sameTarget(cur)) {
                            stillValid = true;
                            break;
                        }
                    }
                }
                if (!stillValid) {
                    stack.set(ModDataComponents.FUSED_SELECTED.get(), ordered.get(0));
                }
            }
        }
    }

    private static boolean isEntryBlacklisted(EssenceEntry entry) {
        return ModConfigs.isBlacklisted(entry.id()) || ModConfigs.isBlacklisted(entry.canonicalItemId());
    }

    public List<EssenceEntry> getOrderedEntries(ItemStack stack, @Nullable HolderLookup.Provider registries) {
        List<EssenceEntry> base = switch (tier) {
            case FUSED -> {
                List<EssenceEntry> raw = getRawStoredEntries(stack);
                if (raw.isEmpty()) {
                    yield raw;
                }
                List<EssenceEntry> filtered = new ArrayList<>(raw.size());
                for (EssenceEntry e : raw) {
                    if (!isEntryBlacklisted(e)) {
                        filtered.add(e);
                    }
                }
                yield filtered;
            }
            case ULTIMATE_SURVIVAL -> EssenceCatalog.getSurvivalCatalog(registries);
            case ULTIMATE_CREATIVE -> isSoulBound(stack)
                    ? EssenceCatalog.getUnrestrictedCreativeCatalog(registries)
                    : EssenceCatalog.getCreativeCatalog(registries);
        };
        return EssenceCatalog.sortEntries(base, getSortMode(stack), registries, tier == Tier.ULTIMATE_CREATIVE);
    }

    @Nullable
    public EssenceEntry getSelectedEntry(ItemStack stack, @Nullable HolderLookup.Provider registries) {
        List<EssenceEntry> entries = getOrderedEntries(stack, registries);
        if (entries.isEmpty()) {
            return null;
        }
        EssenceEntry stored = stack.get(ModDataComponents.FUSED_SELECTED.get());
        if (stored != null) {
            for (EssenceEntry e : entries) {
                if (e.sameTarget(stored)) {
                    return e;
                }
            }
        }
        return entries.get(0);
    }

    public int getSelectedIndex(ItemStack stack, List<EssenceEntry> orderedEntries) {
        if (orderedEntries.isEmpty()) return -1;
        EssenceEntry stored = stack.get(ModDataComponents.FUSED_SELECTED.get());
        if (stored != null) {
            for (int i = 0; i < orderedEntries.size(); i++) {
                if (orderedEntries.get(i).sameTarget(stored)) {
                    return i;
                }
            }
        }
        return 0;
    }

    public void selectEntry(ItemStack stack, EssenceEntry entry, @Nullable Player notifyPlayer, @Nullable HolderLookup.Provider registries) {
        List<EssenceEntry> ordered = getOrderedEntries(stack, registries);
        if (ordered.isEmpty()) return;

        int foundIdx = -1;
        EssenceEntry matched = null;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).sameTarget(entry)) {
                foundIdx = i;
                matched = ordered.get(i);
                break;
            }
        }
        if (matched == null) return;

        stack.set(ModDataComponents.FUSED_SELECTED.get(), matched);
        if (notifyPlayer != null) {
            sendActionBarStatus(notifyPlayer, matched, foundIdx + 1, ordered.size(), false);
        }
    }

    public void cycleSelection(ItemStack stack, int delta, @Nullable Player notifyPlayer,
                               @Nullable HolderLookup.Provider registries, boolean autoSwitched) {
        List<EssenceEntry> ordered = getOrderedEntries(stack, registries);
        if (ordered.isEmpty()) return;

        int cur = getSelectedIndex(stack, ordered);
        int next = Math.floorMod(cur + delta, ordered.size());
        EssenceEntry target = ordered.get(next);
        stack.set(ModDataComponents.FUSED_SELECTED.get(), target);
        if (notifyPlayer != null) {
            sendActionBarStatus(notifyPlayer, target, next + 1, ordered.size(), autoSwitched);
        }
    }

    private void sendActionBarStatus(Player player, EssenceEntry entry, int oneBasedIdx, int total, boolean autoSwitched) {
        String label = isCreativeEmptyBucketEntry(entry)
                ? Component.translatable("item.infinity_essence.creative_empty_mode").getString()
                : entry.getDisplayName().getString() + "-" + Component.translatable("item.infinity_essence.essence_bucket.suffix").getString();
        MutableComponent styledTarget = EssenceVisuals.styledName(label);
        String key = autoSwitched
                ? "actionbar.infinity_essence.fused_auto_next"
                : "actionbar.infinity_essence.fused_switched";
        player.displayClientMessage(Component.translatable(key, oneBasedIdx, total, styledTarget), true);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return tier == Tier.ULTIMATE_CREATIVE || tier == Tier.ULTIMATE_SURVIVAL;
    }

    @Override
    public Component getName(ItemStack stack) {
        String baseName = Component.translatable(getDescriptionId(stack)).getString();
        EssenceEntry selected = getSelectedEntry(stack, null);
        StringBuilder sb = new StringBuilder(baseName);
        if (selected != null) {
            String selLabel = isCreativeEmptyBucketEntry(selected)
                    ? Component.translatable("item.infinity_essence.creative_empty_mode").getString()
                    : selected.getDisplayName().getString();
            sb.append(" [").append(selLabel).append("]");
        }
        if (isEmptyVessel(stack)) {
            sb.append(Component.translatable("item.infinity_essence.fused.empty_suffix").getString());
        }
        return EssenceVisuals.styledName(sb.toString());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        EssenceEntry selected = getSelectedEntry(stack, level.registryAccess());
        boolean creativeEmptyMode = isCreativeEmptyBucketEntry(selected);
        boolean emptyVessel = isEmptyVessel(stack);

        boolean needFluidRaycast = emptyVessel || creativeEmptyMode;
        BlockHitResult hitResult = getPlayerPOVHitResult(level, player,
                needFluidRaycast ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE);

        // Shift + Right-Click Air => Open Searchable Selection GUI on Client
        if (player.isShiftKeyDown() && hitResult.getType() == HitResult.Type.MISS) {
            if (level.isClientSide && clientScreenOpener != null) {
                clientScreenOpener.accept(hand);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }

        // Creative Ultimate Bucket index 0 (Empty Bucket mode) => Scoop ANY fluid into a bucket (or clear without adding if void mode is enabled)
        if (creativeEmptyMode) {
            if (hitResult.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = hitResult.getBlockPos();
                if (level.mayInteract(player, hitPos)) {
                    boolean suppressAddToInventory = player.hasInfiniteMaterials() || isEmptyVoidMode(stack);
                    if (EssenceLogManager.isEssenceLogged(level, hitPos)) {
                        ResourceLocation scoopedId = !level.isClientSide ? resolveSourceCanonicalId(level, hitPos) : null;
                        ItemStack picked = EssenceLogManager.pickupFromBlock(player, level, hitPos);
                        if (!picked.isEmpty()) {
                            if (!level.isClientSide) {
                                unmarkPoured(stack, scoopedId);
                                if (!suppressAddToInventory && !player.getInventory().add(picked)) {
                                    player.drop(picked, false);
                                }
                            }
                            player.playSound(SoundEvents.BUCKET_FILL, 1.0F, 1.0F);
                            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                        }
                    }
                    BlockState state = level.getBlockState(hitPos);
                    if (state.getBlock() instanceof BucketPickup bucketPickup) {
                        ResourceLocation scoopedId = (!level.isClientSide && state.is(ModBlocks.ESSENCE_FLUID_BLOCK.get()))
                                ? resolveSourceCanonicalId(level, hitPos) : null;
                        ItemStack picked = bucketPickup.pickupBlock(player, level, hitPos, state);
                        if (!picked.isEmpty()) {
                            if (!level.isClientSide) {
                                unmarkPoured(stack, scoopedId);
                                if (!suppressAddToInventory && !player.getInventory().add(picked)) {
                                    player.drop(picked, false);
                                }
                            }
                            bucketPickup.getPickupSound(state).ifPresentOrElse(
                                    snd -> player.playSound(snd, 1.0F, 1.0F),
                                    () -> player.playSound(SoundEvents.BUCKET_FILL, 1.0F, 1.0F)
                            );
                            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                        }
                    }
                }
            }
            return InteractionResultHolder.pass(stack);
        }

        // Empty Fused Vessel (Survival) => Scoop ANY Essence source block to refill without losing entries
        if (emptyVessel) {
            if (hitResult.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = hitResult.getBlockPos();
                if (level.mayInteract(player, hitPos)) {
                    BlockState state = level.getBlockState(hitPos);
                    if (EssenceLogManager.isEssenceLogged(level, hitPos)) {
                        if (!level.isClientSide) {
                            ResourceLocation scoopedId = resolveSourceCanonicalId(level, hitPos);
                            EssenceLogManager.removeEssenceLogged(level, hitPos, true, true);
                            stack.set(ModDataComponents.FUSED_EMPTY.get(), false);
                            unmarkPoured(stack, scoopedId);
                            if (tier == Tier.ULTIMATE_SURVIVAL && level instanceof ServerLevel sl) {
                                EssenceWorldState.get(sl.getServer()).markSurvivalUltimateUsed(player.getUUID());
                            }
                        }
                        level.playSound(player, hitPos, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1.0F, 1.1F);
                        level.playSound(player, hitPos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
                        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                    }
                    if (state.is(ModBlocks.ESSENCE_FLUID_BLOCK.get()) && state.getValue(LiquidBlock.LEVEL) == 0) {
                        if (!level.isClientSide) {
                            ResourceLocation scoopedId = resolveSourceCanonicalId(level, hitPos);
                            level.setBlock(hitPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL_IMMEDIATE);
                            stack.set(ModDataComponents.FUSED_EMPTY.get(), false);
                            unmarkPoured(stack, scoopedId);
                            if (tier == Tier.ULTIMATE_SURVIVAL && level instanceof ServerLevel sl) {
                                EssenceWorldState.get(sl.getServer()).markSurvivalUltimateUsed(player.getUUID());
                            }
                        }
                        level.playSound(player, hitPos, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1.0F, 1.1F);
                        level.playSound(player, hitPos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
                        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
                    }
                }
            }
            return InteractionResultHolder.pass(stack);
        }

        // Full Fused Vessel => Pour the currently selected Essence entry
        if (hitResult.getType() != HitResult.Type.BLOCK || selected == null) {
            return InteractionResultHolder.pass(stack);
        }

        BlockPos hitPos = hitResult.getBlockPos();
        Direction direction = hitResult.getDirection();
        BlockPos offsetPos = hitPos.relative(direction);
        if (!level.mayInteract(player, hitPos) || !player.mayUseItemAt(offsetPos, direction, stack)) {
            return InteractionResultHolder.fail(stack);
        }

        BlockState clickedState = level.getBlockState(hitPos);
        BlockPos targetPos = (clickedState.canBeReplaced(this.content)
                || canBlockContainFluid(player, level, hitPos, clickedState)) ? hitPos : offsetPos;

        EssenceFluid.PendingBoundData prev = EssenceFluid.PENDING_BOUND_DATA.get();
        EssenceLiquidBlock.SWAPPED_OUT_BUCKET.remove();
        boolean placed;
        ItemStack swappedOut = ItemStack.EMPTY;
        try {
            EssenceFluid.PENDING_BOUND_DATA.set(new EssenceFluid.PendingBoundData(
                    selected.blockIdOrNull(), selected.itemIdOrNull(), selected.extraNbtOrNull()));
            placed = super.emptyContents(player, level, targetPos, hitResult, stack);
            if (placed) {
                ItemStack captured = EssenceLiquidBlock.SWAPPED_OUT_BUCKET.get();
                if (captured != null && !captured.isEmpty()) {
                    swappedOut = captured;
                }
                if (level.getBlockEntity(targetPos) instanceof EssenceFluidBlockEntity be
                        && !be.matchesBoundData(selected.blockIdOrNull(), selected.itemIdOrNull(), selected.extraNbtOrNull())) {
                    be.setBoundData(selected.blockIdOrNull(), selected.itemIdOrNull(), selected.extraNbtOrNull());
                }
            }
        } finally {
            EssenceLiquidBlock.SWAPPED_OUT_BUCKET.remove();
            if (prev != null) {
                EssenceFluid.PENDING_BOUND_DATA.set(prev);
            } else {
                EssenceFluid.PENDING_BOUND_DATA.remove();
            }
        }

        if (!placed) {
            return InteractionResultHolder.fail(stack);
        }

        if (!level.isClientSide) {
            if (tier == Tier.ULTIMATE_SURVIVAL && level instanceof ServerLevel sl) {
                EssenceWorldState.get(sl.getServer()).markSurvivalUltimateUsed(player.getUUID());
            }
            // Record this entry as poured out (unrecovered) so the selection GUI marks it until scooped back
            markPoured(stack, selected);

            if (!swappedOut.isEmpty()) {
                if (swappedOut.getItem() instanceof EssenceBucketItem && EssenceBucketItem.hasBoundTarget(swappedOut)) {
                    ResourceLocation swappedId = EssenceEntry.resolveCanonicalItemId(
                            EssenceBucketItem.getBoundBlockId(swappedOut),
                            EssenceBucketItem.getBoundItemId(swappedOut));
                    unmarkPoured(stack, swappedId);
                }
                if (!player.hasInfiniteMaterials()) {
                    // SWAP mode: return the previous source's bucket to inventory in Survival
                    if (!player.getInventory().add(swappedOut)) {
                        player.drop(swappedOut, false);
                    }
                }
            }

            if (tier == Tier.ULTIMATE_CREATIVE) {
                // Creative Ultimate Bucket pours infinitely (never empties); still respects AUTO_NEXT if configured
                if (ModConfigs.fusedPourMode == ModConfigs.FusedPourMode.AUTO_NEXT) {
                    cycleSelection(stack, 1, player, level.registryAccess(), true);
                }
            } else if (!player.hasInfiniteMaterials()) {
                if (ModConfigs.fusedPourMode == ModConfigs.FusedPourMode.AUTO_NEXT) {
                    cycleSelection(stack, 1, player, level.registryAccess(), true);
                } else {
                    stack.set(ModDataComponents.FUSED_EMPTY.get(), true);
                }
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    protected void playEmptySound(@Nullable Player player, LevelAccessor level, BlockPos pos) {
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        List<EssenceEntry> entries = getOrderedEntries(stack, context.registries());
        EssenceEntry selected = getSelectedEntry(stack, context.registries());

        if (selected != null) {
            int idx = getSelectedIndex(stack, entries) + 1;
            Component nameComp = isCreativeEmptyBucketEntry(selected)
                    ? Component.translatable("item.infinity_essence.creative_empty_mode")
                    : selected.getDisplayName();
            tooltip.add(Component.translatable("tooltip.infinity_essence.fused.current",
                            nameComp, idx, entries.size())
                    .withStyle(ChatFormatting.AQUA));
        }

        int pouredCount = getPouredIds(stack).size();
        if (pouredCount > 0) {
            tooltip.add(Component.translatable("tooltip.infinity_essence.fused.poured_count", pouredCount)
                    .withStyle(ChatFormatting.DARK_AQUA));
        }

        if (isEmptyVessel(stack)) {
            tooltip.add(Component.translatable("tooltip.infinity_essence.fused.empty_hint")
                    .withStyle(ChatFormatting.YELLOW));
        }

        if (tier == Tier.FUSED) {
            tooltip.add(Component.translatable(
                            "tooltip.infinity_essence.fused.tier_fused",
                            ModConfigs.ultimateMinEntriesPerBucket,
                            ModConfigs.getUltimateCenterItemDisplayName())
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        } else {
            String tierHintKey = (tier == Tier.ULTIMATE_SURVIVAL)
                    ? "tooltip.infinity_essence.fused.tier_ultimate"
                    : "tooltip.infinity_essence.fused.tier_creative";
            tooltip.add(Component.translatable(tierHintKey).withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        tooltip.add(Component.translatable("tooltip.infinity_essence.fused.controls_scroll")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.infinity_essence.fused.controls_gui")
                .withStyle(ChatFormatting.GRAY));
    }
}
