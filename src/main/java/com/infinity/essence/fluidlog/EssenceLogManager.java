package com.infinity.essence.fluidlog;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.network.EssenceLoggedBlockSyncPayload;
import com.infinity.essence.network.EssenceLoggedChunkSyncPayload;
import com.infinity.essence.registry.ModAttachments;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Central manager for Essence-logged vanilla waterloggable blocks ("含原液").
 * Stores data directly on LevelChunk via ModAttachments.ESSENCE_LOGGED for O(1) lookup,
 * zero memory leaks on unload, and clean world compatibility.
 */
public final class EssenceLogManager {

    private static final Map<ResourceKey<Level>, Set<ChunkPos>> ACTIVE_SERVER_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Map<Long, EssenceFluidBlockEntity.ClockTargetCache>> CLOCK_CACHES = new ConcurrentHashMap<>();
    private static volatile Consumer<BlockPos> clientSectionDirtyCallback;

    /**
     * Set briefly during ESSENCE_FLUID_BLOCK <-> Essence-logged transitions at the same BlockPos
     * so custom Ender Pearl waypoint names/UUIDs are preserved seamlessly.
     */
    public static final ThreadLocal<BlockPos> PRESERVING_WAYPOINT_POS = new ThreadLocal<>();

    private EssenceLogManager() {}

    public static void setClientSectionDirtyCallback(Consumer<BlockPos> callback) {
        clientSectionDirtyCallback = callback;
    }

    private static void notifyClientSectionDirty(BlockPos pos) {
        Consumer<BlockPos> cb = clientSectionDirtyCallback;
        if (cb != null) {
            cb.accept(pos);
        }
    }

    // ==================== Ultra-Fast O(1) Query API ====================

    public static boolean isEssenceLoggedInChunk(LevelChunk chunk, int x, int y, int z) {
        if (!chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return false;
        }
        return chunk.getData(ModAttachments.ESSENCE_LOGGED).contains(BlockPos.asLong(x, y, z));
    }

    @Nullable
    public static EssenceLogEntry getEntryInChunk(LevelChunk chunk, BlockPos pos) {
        if (!chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return null;
        }
        return chunk.getData(ModAttachments.ESSENCE_LOGGED).get(pos);
    }

    public static boolean isEssenceLogged(@Nullable BlockGetter getter, BlockPos pos) {
        return getEntry(getter, pos) != null;
    }

    @Nullable
    public static EssenceLogEntry getEntry(@Nullable BlockGetter getter, BlockPos pos) {
        if (getter == null) {
            return null;
        }
        if (getter instanceof LevelChunk lc) {
            return getEntryInChunk(lc, pos);
        }
        if (getter instanceof Level level) {
            ChunkAccess chunk = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
            if (chunk instanceof LevelChunk lc) {
                return getEntryInChunk(lc, pos);
            }
            return null;
        }
        if (getter instanceof LevelAccessor accessor) {
            ChunkAccess chunk = accessor.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
            if (chunk instanceof LevelChunk lc) {
                return getEntryInChunk(lc, pos);
            }
            return null;
        }
        return null;
    }

    public static boolean isPreservingWaypointAt(BlockPos pos) {
        BlockPos preserved = PRESERVING_WAYPOINT_POS.get();
        return preserved != null && preserved.equals(pos);
    }

    // ==================== Mutation & Sync API ====================

    public static boolean setEssenceLogged(Level level, BlockPos pos, EssenceLogEntry entry, boolean syncToClients) {
        ChunkAccess chunkAccess = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
        if (!(chunkAccess instanceof LevelChunk chunk)) {
            return false;
        }

        EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
        data.put(pos, entry);
        chunk.setUnsaved(true);

        if (level instanceof ServerLevel sl) {
            trackActiveChunk(sl, chunk.getPos());
            if (entry.isEnderPearlEssence()) {
                EssenceWaypointData.get(sl.getServer()).ensureWaypoint(sl, pos);
            }
            sl.getChunkSource().getLightEngine().checkBlock(pos);
            sl.scheduleTick(pos, ModFluids.ESSENCE_SOURCE.get(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
            EssenceFluid.propagateBoundDataFromSource(sl, pos, entry.boundBlockId(), entry.boundItemId(), entry.boundExtraNbt());
            if (syncToClients) {
                PacketDistributor.sendToPlayersTrackingChunk(sl, chunk.getPos(), new EssenceLoggedBlockSyncPayload(pos.immutable(), entry));
            }
        } else {
            level.getChunkSource().getLightEngine().checkBlock(pos);
            notifyClientSectionDirty(pos);
        }
        return true;
    }

    @Nullable
    public static EssenceLogEntry removeEssenceLogged(Level level, BlockPos pos, boolean removeWaypoint, boolean syncToClients) {
        ChunkAccess chunkAccess = level.getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, false);
        if (!(chunkAccess instanceof LevelChunk chunk) || !chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return null;
        }

        EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
        EssenceLogEntry removed = data.remove(pos);
        if (removed == null) {
            return null;
        }
        chunk.setUnsaved(true);

        if (level instanceof ServerLevel sl) {
            if (data.isEmpty()) {
                untrackActiveChunk(sl, chunk.getPos());
            }
            clearClockCache(sl, pos);
            if (removeWaypoint && removed.isEnderPearlEssence() && !isPreservingWaypointAt(pos)) {
                EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
            }
            sl.getChunkSource().getLightEngine().checkBlock(pos);
            // Notify neighboring fluid cells so flowing Essence drains away cleanly
            BlockState state = level.getBlockState(pos);
            sl.updateNeighborsAt(pos, state.getBlock());
            for (Direction dir : Direction.values()) {
                BlockPos adj = pos.relative(dir);
                if (sl.getFluidState(adj).getFluidType() == ModFluids.ESSENCE_FLUID_TYPE.get()) {
                    sl.scheduleTick(adj, sl.getFluidState(adj).getType(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
                }
            }
            if (syncToClients) {
                PacketDistributor.sendToPlayersTrackingChunk(sl, chunk.getPos(), new EssenceLoggedBlockSyncPayload(pos.immutable(), null));
            }
        } else {
            level.getChunkSource().getLightEngine().checkBlock(pos);
            notifyClientSectionDirty(pos);
        }
        return removed;
    }

    /**
     * Pours Essence from any Essence bucket into a vanilla waterloggable block.
     */
    public static boolean placeFromBucket(@Nullable Player player, Level level, BlockPos pos, BlockState state) {
        if (!EssenceLogHelper.canBeEssenceLogged(player, level, pos, state)) {
            return false;
        }
        EssenceFluid.PendingBoundData pending = EssenceFluid.PENDING_BOUND_DATA.get();
        EssenceLogEntry entry = (pending != null && pending.hasTarget())
                ? EssenceLogEntry.of(pending.blockId(), pending.itemId(), pending.extraNbt())
                : EssenceLogEntry.UNBOUND;

        if (!level.isClientSide) {
            setEssenceLogged(level, pos, entry, true);
        } else {
            // Immediate client-side visual feedback; server packet confirms right after
            setEssenceLogged(level, pos, entry, false);
        }

        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
        return true;
    }

    /**
     * Replaces (or swaps) the Essence inside an already Essence-logged vanilla block when
     * {@code ModConfigs.sourcePlacementMode} is SWAP or REPLACE. Returns false if identical.
     */
    public static boolean replaceFromBucket(@Nullable Player player, Level level, BlockPos pos,
                                            BlockState state, boolean captureOldForSwap) {
        if (!EssenceLogHelper.canStayEssenceLogged(state)) {
            return false;
        }
        EssenceLogEntry existing = getEntry(level, pos);
        if (existing == null) {
            return false;
        }
        EssenceFluid.PendingBoundData pending = EssenceFluid.PENDING_BOUND_DATA.get();
        EssenceLogEntry entry = (pending != null && pending.hasTarget())
                ? EssenceLogEntry.of(pending.blockId(), pending.itemId(), pending.extraNbt())
                : EssenceLogEntry.UNBOUND;

        if (existing.equals(entry)) {
            return false;
        }

        if (captureOldForSwap && player != null) {
            EssenceLiquidBlock.SWAPPED_OUT_BUCKET.set(existing.toBucketStack());
        }

        if (level instanceof ServerLevel sl) {
            if (existing.isEnderPearlEssence() && !entry.isEnderPearlEssence()) {
                EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
            }
            clearClockCache(sl, pos);
            setEssenceLogged(level, pos, entry, true);
        } else {
            setEssenceLogged(level, pos, entry, false);
        }

        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
        return true;
    }

    /**
     * Scoops Essence out of an Essence-logged vanilla block, leaving the block intact and returning
     * the corresponding bound or blank Essence Bucket ItemStack (or ItemStack.EMPTY if not logged).
     */
    public static ItemStack pickupFromBlock(@Nullable Player player, Level level, BlockPos pos) {
        EssenceLogEntry existing = getEntry(level, pos);
        if (existing == null) {
            return ItemStack.EMPTY;
        }
        if (!level.isClientSide) {
            EssenceLogEntry removed = removeEssenceLogged(level, pos, true, true);
            if (removed == null) {
                return ItemStack.EMPTY;
            }
            level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.65F, 1.2F);
            return removed.toBucketStack();
        }
        // Client prediction: return matching stack so hand swings cleanly
        return existing.toBucketStack();
    }

    // ==================== Chunk Lifecycle & Client Sync ====================

    public static void onServerChunkLoad(ServerLevel level, LevelChunk chunk) {
        if (chunk.hasData(ModAttachments.ESSENCE_LOGGED) && !chunk.getData(ModAttachments.ESSENCE_LOGGED).isEmpty()) {
            trackActiveChunk(level, chunk.getPos());
        }
    }

    public static void onServerChunkUnload(ServerLevel level, LevelChunk chunk) {
        untrackActiveChunk(level, chunk.getPos());
        if (chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            for (BlockPos pos : chunk.getData(ModAttachments.ESSENCE_LOGGED).snapshotAllPositions()) {
                clearClockCache(level, pos);
            }
        }
    }

    public static void onChunkWatched(ServerPlayer player, ServerLevel level, LevelChunk chunk) {
        if (!chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
            return;
        }
        EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
        if (data.isEmpty()) {
            return;
        }
        Map<BlockPos, EssenceLogEntry> snapshot = new HashMap<>(data.size());
        for (Map.Entry<BlockPos, EssenceLogEntry> e : data.snapshotEntries()) {
            snapshot.put(e.getKey(), e.getValue());
        }
        PacketDistributor.sendToPlayer(player, new EssenceLoggedChunkSyncPayload(chunk.getPos().x, chunk.getPos().z, snapshot));
    }

    public static void clearAllServerCaches() {
        ACTIVE_SERVER_CHUNKS.clear();
        CLOCK_CACHES.clear();
    }

    private static void trackActiveChunk(ServerLevel level, ChunkPos pos) {
        ACTIVE_SERVER_CHUNKS.computeIfAbsent(level.dimension(), k -> ConcurrentHashMap.newKeySet()).add(pos);
    }

    private static void untrackActiveChunk(ServerLevel level, ChunkPos pos) {
        Set<ChunkPos> set = ACTIVE_SERVER_CHUNKS.get(level.dimension());
        if (set != null) {
            set.remove(pos);
        }
    }

    private static EssenceFluidBlockEntity.ClockTargetCache getClockCache(ServerLevel level, BlockPos pos) {
        return CLOCK_CACHES
                .computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(pos.asLong(), k -> new EssenceFluidBlockEntity.ClockTargetCache());
    }

    private static void clearClockCache(ServerLevel level, BlockPos pos) {
        Map<Long, EssenceFluidBlockEntity.ClockTargetCache> map = CLOCK_CACHES.get(level.dimension());
        if (map != null) {
            map.remove(pos.asLong());
        }
    }

    // ==================== Server Ticking (Special Auras + Hostile Mob Execution) ====================

    public static void tickServerLevel(ServerLevel level) {
        Set<ChunkPos> activeChunks = ACTIVE_SERVER_CHUNKS.get(level.dimension());
        if (activeChunks == null || activeChunks.isEmpty()) {
            return;
        }

        long now = level.getGameTime();
        for (ChunkPos chunkPos : List.copyOf(activeChunks)) {
            ChunkAccess access = level.getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, false);
            if (!(access instanceof LevelChunk chunk) || !chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
                activeChunks.remove(chunkPos);
                continue;
            }
            EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
            if (data.isEmpty()) {
                activeChunks.remove(chunkPos);
                continue;
            }

            for (Map.Entry<BlockPos, EssenceLogEntry> pair : data.snapshotEntries()) {
                BlockPos pos = pair.getKey();
                EssenceLogEntry entry = pair.getValue();

                // Self-heal if block state became ineligible externally
                BlockState state = chunk.getBlockState(pos);
                if (!EssenceLogHelper.canStayEssenceLogged(state)) {
                    removeEssenceLogged(level, pos, true, true);
                    continue;
                }

                // 1. Special source auras (Bone Meal 9x9, Clock 9x9x9, Lodestone 9x9x9)
                switch (entry.specialType()) {
                    case BONE_MEAL -> {
                        if (ModConfigs.enableBoneMealEssenceEffect) {
                            EssenceFluidBlockEntity.tickBoneMealAuraAt(level, pos);
                        }
                    }
                    case CLOCK -> {
                        if (ModConfigs.enableClockEssenceEffect) {
                            EssenceFluidBlockEntity.tickClockAuraAt(level, pos, getClockCache(level, pos));
                        }
                    }
                    case LODESTONE -> {
                        if (ModConfigs.enableLodestoneEssenceEffect) {
                            EssenceFluidBlockEntity.tickLodestoneAuraAt(level, pos);
                        }
                    }
                    case ENCHANTED_BOOK -> {
                        if (ModConfigs.enableEnchantedBookEssenceEffect && Math.floorMod(now + pos.asLong(), 5) == 0) {
                            List<ItemEntity> dropped = level.getEntitiesOfClass(
                                    ItemEntity.class,
                                    new AABB(pos).inflate(0.15),
                                    ItemEntity::isAlive
                            );
                            for (ItemEntity itemEntity : dropped) {
                                EnchantedBookEssenceHelper.tryEnchantDroppedItem(level, pos, entry.boundExtraNbt(), itemEntity, false);
                            }
                        }
                    }
                    case GRINDSTONE -> {
                        if (ModConfigs.enableGrindstoneEssenceEffect && Math.floorMod(now + pos.asLong(), 5) == 0) {
                            List<ItemEntity> dropped = level.getEntitiesOfClass(
                                    ItemEntity.class,
                                    new AABB(pos).inflate(0.15),
                                    ItemEntity::isAlive
                            );
                            for (ItemEntity itemEntity : dropped) {
                                EnchantedBookEssenceHelper.tryGrindstoneDisenchant(level, pos, itemEntity, false);
                            }
                        }
                    }
                    default -> {}
                }

                if (EssenceFluidBlockEntity.GRASS_BLOCK_ID.equals(entry.boundBlockId())) {
                    EssenceFluidBlockEntity.tickGrassCornerCheck(level, pos);
                }

                // 2. Hostile mob execution inside Essence-logged blocks (lightweight staggered check)
                if (ModConfigs.enableHostileExecution && Math.floorMod(now + pos.asLong(), 4) == 0) {
                    List<LivingEntity> hostiles = level.getEntitiesOfClass(
                            LivingEntity.class,
                            new AABB(pos).inflate(0.12),
                            e -> e.isAlive() && e instanceof Enemy
                    );
                    for (LivingEntity mob : hostiles) {
                        if (mob.isOnFire()) {
                            mob.clearFire();
                        }
                        EssenceLiquidBlock.handleHostileContact(level, mob);
                    }
                }
            }
        }
    }

    /**
     * Checks whether a ServerPlayer is currently intersecting an Essence-logged vanilla block,
     * and applies full player recovery + special contact effects (Milk, Golden Apples, Ender Pearl).
     */
    public static void tickPlayerContact(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        Set<ChunkPos> activeChunks = ACTIVE_SERVER_CHUNKS.get(level.dimension());
        if (activeChunks == null || activeChunks.isEmpty()) {
            return;
        }

        AABB box = player.getBoundingBox();
        int minX = (int) Math.floor(box.minX);
        int maxX = (int) Math.floor(box.maxX);
        int minY = (int) Math.floor(box.minY);
        int maxY = (int) Math.floor(box.maxY);
        int minZ = (int) Math.floor(box.minZ);
        int maxZ = (int) Math.floor(box.maxZ);

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                ChunkPos cp = new ChunkPos(x >> 4, z >> 4);
                if (!activeChunks.contains(cp)) {
                    continue;
                }
                ChunkAccess access = level.getChunk(cp.x, cp.z, ChunkStatus.FULL, false);
                if (!(access instanceof LevelChunk chunk) || !chunk.hasData(ModAttachments.ESSENCE_LOGGED)) {
                    continue;
                }
                EssenceLoggedChunkData data = chunk.getData(ModAttachments.ESSENCE_LOGGED);
                for (int y = minY; y <= maxY; y++) {
                    EssenceLogEntry entry = data.get(BlockPos.asLong(x, y, z));
                    if (entry != null) {
                        cursor.set(x, y, z);
                        BlockPos hitPos = cursor.immutable();
                        if (player.isOnFire()) {
                            player.clearFire();
                        }
                        if (ModConfigs.enablePlayerRecovery) {
                            EssenceLiquidBlock.handlePlayerContact(level, player);
                        }
                        EssenceLiquidBlock.handleSpecialPlayerContactForType(level, hitPos, entry.specialType(), player);
                        return;
                    }
                }
            }
        }
    }
}
