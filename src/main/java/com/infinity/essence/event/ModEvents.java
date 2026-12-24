package com.infinity.essence.event;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.command.EssenceCommand;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.recipe.EssenceBindingRecipe;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@EventBusSubscriber(modid = InfinityEssenceMod.MODID, bus = EventBusSubscriber.Bus.GAME)
public class ModEvents {

    private static final String TAG_SOUL_BOUND_STASH = "InfinitySoulBoundDeathKeep";

    private record StashedItem(int slot, ItemStack stack) {}

    private static final Map<UUID, List<StashedItem>> SOUL_BOUND_DEATH_STASH = new ConcurrentHashMap<>();

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        EssenceCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onItemCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getCrafting().getItem() instanceof EssenceBucketItem)) {
            return;
        }
        int baseRequired = Math.max(1, ModConfigs.requiredItemCount);
        if (baseRequired <= 1) {
            return;
        }

        Container inv = event.getInventory();
        int vesselSlot = -1;
        int occupiedTargetSlots = 0;
        ItemStack sampleTarget = ItemStack.EMPTY;

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (vesselSlot == -1 && stack.is(ModItems.BLANK_ESSENCE_BUCKET.get())) {
                vesselSlot = i;
                continue;
            }
            if (sampleTarget.isEmpty()) {
                sampleTarget = stack;
            }
            occupiedTargetSlots++;
        }

        if (vesselSlot == -1 || sampleTarget.isEmpty()) {
            return;
        }

        int required = EssenceBindingRecipe.effectiveRequiredCount(sampleTarget);
        int extraToRemove = required - occupiedTargetSlots;
        if (extraToRemove <= 0) {
            return;
        }

        for (int i = 0; i < inv.getContainerSize() && extraToRemove > 0; i++) {
            if (i == vesselSlot) {
                continue;
            }
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getCount() > 1) {
                int removable = Math.min(extraToRemove, stack.getCount() - 1);
                stack.shrink(removable);
                extraToRemove -= removable;
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDrops(LivingDropsEvent event) {
        LivingEntity entity = event.getEntity();

        // Fallback net: keep soul-bound items on any death (including modded/external slots)
        if (entity instanceof ServerPlayer player) {
            List<StashedItem> kept = null;
            Iterator<ItemEntity> it = event.getDrops().iterator();
            while (it.hasNext()) {
                ItemEntity drop = it.next();
                ItemStack st = drop.getItem();
                if (FusedEssenceBucketItem.isSoulBound(st)) {
                    if (kept == null) kept = new ArrayList<>();
                    kept.add(new StashedItem(-1, st.copy()));
                    it.remove();
                }
            }
            if (kept != null && !kept.isEmpty()) {
                recordDeathKeepItems(player, kept);
            }
        }

        int multiplier = ModConfigs.hostileDropMultiplier;
        if (!ModConfigs.enableHostileExecution || multiplier == 1) {
            return;
        }

        if (!(entity instanceof Enemy)) {
            return;
        }

        Level level = entity.level();
        if (level.isClientSide) {
            return;
        }

        long now = level.getGameTime();
        boolean hitByEssence = false;
        if (entity.getPersistentData().contains(EssenceLiquidBlock.TAG_ESSENCE_LAST_HIT_TICK)) {
            long lastHit = entity.getPersistentData().getLong(EssenceLiquidBlock.TAG_ESSENCE_LAST_HIT_TICK);
            long window = Math.max(40L, ModConfigs.hostileDamageIntervalTicks + 20L);
            if (now - lastHit <= window) {
                hitByEssence = true;
            }
        }
        if (!hitByEssence && (level.getBlockState(entity.blockPosition()).is(ModBlocks.ESSENCE_FLUID_BLOCK.get())
                || EssenceLogManager.isEssenceLogged(level, entity.blockPosition()))) {
            hitByEssence = true;
        }
        if (!hitByEssence) {
            return;
        }

        if (multiplier <= 0) {
            event.getDrops().clear();
            return;
        }

        // Smart stack merging so high multipliers (up to 256x) spawn neat full stacks instead of hundreds of tiny entities
        List<ItemEntity> originalDrops = List.copyOf(event.getDrops());
        for (ItemEntity drop : originalDrops) {
            ItemStack baseStack = drop.getItem();
            if (baseStack.isEmpty()) {
                continue;
            }
            int extraTotalCount = baseStack.getCount() * (multiplier - 1);
            if (extraTotalCount <= 0) {
                continue;
            }
            List<ItemStack> extraStacks = EssenceCrystalBlockEntity.splitIntoStacks(baseStack, extraTotalCount);
            for (ItemStack extraStack : extraStacks) {
                ItemEntity extra = new ItemEntity(level, drop.getX(), drop.getY(), drop.getZ(), extraStack);
                extra.setDeltaMovement(
                        drop.getDeltaMovement().x + (level.random.nextDouble() - 0.5) * 0.08,
                        drop.getDeltaMovement().y + 0.04,
                        drop.getDeltaMovement().z + (level.random.nextDouble() - 0.5) * 0.08
                );
                extra.setDefaultPickUpDelay();
                event.getDrops().add(extra);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        EssenceLiquidBlock.clearEntityTracker(event.getEntity().getUUID());
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        List<StashedItem> kept = new ArrayList<>();
        ItemStack carried = player.containerMenu.getCarried();
        if (FusedEssenceBucketItem.isSoulBound(carried)) {
            kept.add(new StashedItem(-1, carried.copy()));
            player.containerMenu.setCarried(ItemStack.EMPTY);
        }
        if (!player.serverLevel().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            Inventory inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (FusedEssenceBucketItem.isSoulBound(st)) {
                    kept.add(new StashedItem(i, st.copy()));
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
        }
        if (!kept.isEmpty()) {
            recordDeathKeepItems(player, kept);
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        EssenceLiquidBlock.clearEntityTracker(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel sl && event.getChunk() instanceof LevelChunk chunk) {
            EssenceLogManager.onServerChunkLoad(sl, chunk);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel sl && event.getChunk() instanceof LevelChunk chunk) {
            EssenceLogManager.onServerChunkUnload(sl, chunk);
        }
    }

    @SubscribeEvent
    public static void onChunkWatchSent(ChunkWatchEvent.Sent event) {
        EssenceLogManager.onChunkWatched(event.getPlayer(), event.getLevel(), event.getChunk());
    }

    @SubscribeEvent
    public static void onLevelTickPost(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            EssenceLogManager.tickServerLevel(sl);
        }
    }

    @SubscribeEvent
    public static void onPlayerTickPost(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            EssenceLogManager.tickPlayerContact(sp);
        }
    }

    @SubscribeEvent
    public static void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) {
            return;
        }
        BlockPos origin = event.getPos();
        for (Direction dir : Direction.values()) {
            BlockPos adj = origin.relative(dir);
            if (EssenceLogManager.isEssenceLogged(sl, adj)) {
                sl.scheduleTick(adj, ModFluids.ESSENCE_SOURCE.get(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            return;
        }
        restoreSoulBoundItems(event.getEntity(), event.getOriginal());
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        restoreSoulBoundItems(event.getEntity(), null);
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity().isAlive()) {
            restoreSoulBoundItems(event.getEntity(), null);
        }
    }

    private static void recordDeathKeepItems(ServerPlayer player, List<StashedItem> items) {
        List<StashedItem> list = SOUL_BOUND_DEATH_STASH.computeIfAbsent(player.getUUID(), k -> new ArrayList<>());
        list.addAll(items);
        saveDeathKeepToPersistentData(player, list);
    }

    private static void saveDeathKeepToPersistentData(ServerPlayer player, List<StashedItem> items) {
        ListTag listTag = new ListTag();
        for (StashedItem entry : items) {
            if (entry.stack().isEmpty()) continue;
            CompoundTag itemEntry = new CompoundTag();
            itemEntry.putInt("Slot", entry.slot());
            itemEntry.put("Item", entry.stack().save(player.registryAccess()));
            listTag.add(itemEntry);
        }
        player.getPersistentData().put(TAG_SOUL_BOUND_STASH, listTag);
    }

    private static List<StashedItem> loadDeathKeepFromPersistentData(Player target, Player source) {
        CompoundTag data = source.getPersistentData();
        if (!data.contains(TAG_SOUL_BOUND_STASH, Tag.TAG_LIST)) {
            return List.of();
        }
        ListTag listTag = data.getList(TAG_SOUL_BOUND_STASH, Tag.TAG_COMPOUND);
        List<StashedItem> loaded = new ArrayList<>(listTag.size());
        for (int i = 0; i < listTag.size(); i++) {
            CompoundTag itemEntry = listTag.getCompound(i);
            int slot = itemEntry.contains("Slot", Tag.TAG_INT) ? itemEntry.getInt("Slot") : -1;
            ItemStack st = ItemStack.parseOptional(target.registryAccess(), itemEntry.getCompound("Item"));
            if (!st.isEmpty()) {
                loaded.add(new StashedItem(slot, st));
            }
        }
        return loaded;
    }

    private static void restoreSoulBoundItems(Player player, Player original) {
        List<StashedItem> stashed = SOUL_BOUND_DEATH_STASH.remove(player.getUUID());
        if ((stashed == null || stashed.isEmpty()) && original != null) {
            stashed = loadDeathKeepFromPersistentData(player, original);
        }
        if (stashed == null || stashed.isEmpty()) {
            stashed = loadDeathKeepFromPersistentData(player, player);
        }
        if (original != null) {
            original.getPersistentData().remove(TAG_SOUL_BOUND_STASH);
        }
        player.getPersistentData().remove(TAG_SOUL_BOUND_STASH);
        if (stashed == null || stashed.isEmpty()) {
            return;
        }
        Inventory inv = player.getInventory();
        for (StashedItem entry : stashed) {
            ItemStack stack = entry.stack();
            if (stack.isEmpty()) continue;
            int slot = entry.slot();
            if (slot >= 0 && slot < inv.getContainerSize() && inv.getItem(slot).isEmpty()) {
                inv.setItem(slot, stack);
            } else if (!inv.add(stack)) {
                ItemStack displaced = inv.getItem(0);
                inv.setItem(0, stack);
                if (!displaced.isEmpty()) {
                    player.drop(displaced, false);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        EssenceLiquidBlock.clearAllTrackers();
        EssenceLogManager.clearAllServerCaches();
        SOUL_BOUND_DEATH_STASH.clear();
    }
}
