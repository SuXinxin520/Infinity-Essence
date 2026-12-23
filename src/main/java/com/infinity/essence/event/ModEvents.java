package com.infinity.essence.event;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.command.EssenceCommand;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluidlog.EssenceLogHelper;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.item.EssenceBucketItem;
import com.infinity.essence.item.FusedEssenceBucketItem;
import com.infinity.essence.recipe.EssenceBindingRecipe;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemExpireEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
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

    private static final Map<UUID, List<ItemStack>> SOUL_BOUND_DEATH_STASH = new ConcurrentHashMap<>();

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

    @SubscribeEvent
    public static void onLivingDrops(LivingDropsEvent event) {
        LivingEntity entity = event.getEntity();

        // Soul-bound protection: never drop soul-bound items on player death
        if (entity instanceof ServerPlayer player && !player.isCreative()) {
            List<ItemStack> kept = null;
            Iterator<ItemEntity> it = event.getDrops().iterator();
            while (it.hasNext()) {
                ItemEntity drop = it.next();
                ItemStack st = drop.getItem();
                if (FusedEssenceBucketItem.isSoulBound(st)) {
                    if (kept == null) kept = new ArrayList<>();
                    kept.add(st.copy());
                    it.remove();
                }
            }
            if (kept != null && !kept.isEmpty()) {
                SOUL_BOUND_DEATH_STASH.computeIfAbsent(player.getUUID(), k -> new ArrayList<>()).addAll(kept);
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

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        EssenceLiquidBlock.clearEntityTracker(event.getEntity().getUUID());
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
        restoreSoulBoundItems(event.getEntity());
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        restoreSoulBoundItems(event.getEntity());
    }

    private static void restoreSoulBoundItems(Player player) {
        List<ItemStack> stashed = SOUL_BOUND_DEATH_STASH.remove(player.getUUID());
        if (stashed == null || stashed.isEmpty()) {
            return;
        }
        for (ItemStack stack : stashed) {
            if (!stack.isEmpty() && !player.getInventory().add(stack)) {
                ItemStack displaced = player.getInventory().getItem(0);
                player.getInventory().setItem(0, stack);
                if (!displaced.isEmpty()) {
                    player.drop(displaced, false);
                }
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onItemToss(ItemTossEvent event) {
        Player player = event.getPlayer();
        if (player == null || player.isCreative()) {
            return;
        }
        ItemStack stack = event.getEntity().getItem();
        if (FusedEssenceBucketItem.isSoulBound(stack)) {
            event.setCanceled(true);
            ItemStack copy = stack.copy();
            if (!player.getInventory().add(copy)) {
                int sel = player.getInventory().selected;
                ItemStack existing = player.getInventory().getItem(sel);
                player.getInventory().setItem(sel, copy);
                if (!existing.isEmpty()) {
                    player.drop(existing, false);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof ItemEntity ie && FusedEssenceBucketItem.isSoulBound(ie.getItem())) {
            ie.setInvulnerable(true);
            ie.setUnlimitedLifetime();
        }
    }

    @SubscribeEvent
    public static void onItemExpire(ItemExpireEvent event) {
        if (FusedEssenceBucketItem.isSoulBound(event.getEntity().getItem())) {
            event.setExtraLife(6000);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        if (!player.isCreative() && FusedEssenceBucketItem.isSoulBound(player.getItemInHand(event.getHand()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        Player player = event.getEntity();
        if (!player.isCreative() && FusedEssenceBucketItem.isSoulBound(player.getItemInHand(event.getHand()))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (player.isCreative()) {
            return;
        }
        ItemStack held = player.getItemInHand(event.getHand());
        if (!FusedEssenceBucketItem.isSoulBound(held)) {
            return;
        }
        // While holding the soul-bound bucket in hand, disallow external block interactions
        // (chests, doors, levers, buttons, crafting tables, etc.), while still allowing
        // bucket fluid pouring/scooping, vanilla waterloggable blocks, and Create fluid tanks.
        BlockState state = event.getLevel().getBlockState(event.getPos());
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        boolean isFluidTank = "create".equals(blockId.getNamespace()) && blockId.getPath().contains("fluid_tank");
        if (!isFluidTank && !EssenceLogHelper.canBeEssenceLogged(player, event.getLevel(), event.getPos(), state)) {
            event.setUseBlock(TriState.FALSE);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        EssenceLiquidBlock.clearAllTrackers();
        EssenceLogManager.clearAllServerCaches();
        SOUL_BOUND_DEATH_STASH.clear();
    }
}
