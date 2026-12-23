package com.infinity.essence.fluidlog;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.data.EssenceWaypointData;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.network.EssenceLoggedBlockSyncPacket;
import com.infinity.essence.network.EssenceLoggedChunkSyncPacket;
import com.infinity.essence.network.ModNetworking;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.util.EnchantedBookEssenceHelper;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Central manager for Essence-logged vanilla waterloggable blocks ("含原液") on 1.20.1 Forge.
 * Server stores persistent data in per-dimension EssenceLoggedWorldData (SavedData);
 * Client stores synced entries in a fast per-chunk cache for rendering & lighting.
 */
public final class EssenceLogManager {

    private static final Map<ResourceKey<Level>, EssenceLoggedWorldData> SERVER_DATA_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Set<ChunkPos>> ACTIVE_SERVER_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Map<Long, EssenceFluidBlockEntity.ClockTargetCache>> CLOCK_CACHES = new ConcurrentHashMap<>();

    // Client-side per-chunk cache (cleared on disconnect / dimension change)
    private static final Long2ObjectOpenHashMap<Long2ObjectOpenHashMap<EssenceLogEntry>> CLIENT_CHUNKS = new Long2ObjectOpenHashMap<>();
    @Nullable
    private static volatile ResourceKey<Level> clientDimension = null;
    private static volatile Consumer<BlockPos> clientSectionDirtyCallback;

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

    private static EssenceLoggedWorldData getServerData(ServerLevel level) {
        return SERVER_DATA_CACHE.computeIfAbsent(level.dimension(), k -> EssenceLoggedWorldData.get(level));
    }

    // ==================== Client Cache API ====================

    public static synchronized void clearClientCache() {
        CLIENT_CHUNKS.clear();
        clientDimension = null;
    }

    private static synchronized void ensureClientDimension(ResourceKey<Level> dim) {
        if (clientDimension != null && !clientDimension.equals(dim)) {
            CLIENT_CHUNKS.clear();
        }
        clientDimension = dim;
    }

    public static synchronized void applyClientBlockSync(Level level, BlockPos pos, @Nullable EssenceLogEntry entry) {
        ensureClientDimension(level.dimension());
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        if (entry != null) {
            CLIENT_CHUNKS.computeIfAbsent(chunkKey, k -> new Long2ObjectOpenHashMap<>()).put(pos.asLong(), entry);
        } else {
            Long2ObjectOpenHashMap<EssenceLogEntry> map = CLIENT_CHUNKS.get(chunkKey);
            if (map != null) {
                map.remove(pos.asLong());
                if (map.isEmpty()) {
                    CLIENT_CHUNKS.remove(chunkKey);
                }
            }
        }
        level.getChunkSource().getLightEngine().checkBlock(pos);
        notifyClientSectionDirty(pos);
    }

    public static synchronized void applyClientChunkSync(Level level, int chunkX, int chunkZ, Map<BlockPos, EssenceLogEntry> entries) {
        ensureClientDimension(level.dimension());
        long chunkKey = ChunkPos.asLong(chunkX, chunkZ);
        if (entries.isEmpty()) {
            CLIENT_CHUNKS.remove(chunkKey);
            return;
        }
        Long2ObjectOpenHashMap<EssenceLogEntry> map = new Long2ObjectOpenHashMap<>(entries.size());
        for (Map.Entry<BlockPos, EssenceLogEntry> e : entries.entrySet()) {
            map.put(e.getKey().asLong(), e.getValue());
        }
        CLIENT_CHUNKS.put(chunkKey, map);
        for (BlockPos pos : entries.keySet()) {
            level.getChunkSource().getLightEngine().checkBlock(pos);
            notifyClientSectionDirty(pos);
        }
    }

    public static synchronized void removeClientChunk(int chunkX, int chunkZ) {
        CLIENT_CHUNKS.remove(ChunkPos.asLong(chunkX, chunkZ));
    }

    public static synchronized List<BlockPos> snapshotAllClientPositions() {
        if (CLIENT_CHUNKS.isEmpty()) {
            return List.of();
        }
        List<BlockPos> out = new ArrayList<>();
        for (Long2ObjectOpenHashMap<EssenceLogEntry> map : CLIENT_CHUNKS.values()) {
            for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
                out.add(BlockPos.of(e.getLongKey()));
            }
        }
        return out;
    }

    // ==================== Ultra-Fast O(1) Query API ====================

    public static boolean isEssenceLoggedInChunk(LevelChunk chunk, int x, int y, int z) {
        return getEntryInChunk(chunk, x, y, z) != null;
    }

    @Nullable
    public static EssenceLogEntry getEntryInChunk(LevelChunk chunk, int x, int y, int z) {
        Level level = chunk.getLevel();
        long chunkKey = chunk.getPos().toLong();
        long posLong = BlockPos.asLong(x, y, z);
        if (level instanceof ServerLevel sl) {
            EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(sl.dimension());
            if (data == null || data.isEmpty()) {
                return null;
            }
            return data.get(chunkKey, posLong);
        }
        return getClientEntry(chunkKey, posLong);
    }

    @Nullable
    public static EssenceLogEntry getEntryInChunk(LevelChunk chunk, BlockPos pos) {
        return getEntryInChunk(chunk, pos.getX(), pos.getY(), pos.getZ());
    }

    private static synchronized @Nullable EssenceLogEntry getClientEntry(long chunkKey, long posLong) {
        if (CLIENT_CHUNKS.isEmpty()) {
            return null;
        }
        Long2ObjectOpenHashMap<EssenceLogEntry> map = CLIENT_CHUNKS.get(chunkKey);
        return map != null ? map.get(posLong) : null;
    }

    public static boolean isEssenceLogged(@Nullable BlockGetter getter, BlockPos pos) {
        return getEntry(getter, pos) != null;
    }

    @Nullable
    public static EssenceLogEntry getEntry(@Nullable BlockGetter getter, BlockPos pos) {
        if (getter == null) {
            return null;
        }
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        long posLong = pos.asLong();
        if (getter instanceof LevelChunk lc) {
            return getEntryInChunk(lc, pos);
        }
        if (getter instanceof ServerLevel sl) {
            EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(sl.dimension());
            return (data == null || data.isEmpty()) ? null : data.get(chunkKey, posLong);
        }
        if (getter instanceof Level) {
            return getClientEntry(chunkKey, posLong);
        }
        return null;
    }

    public static List<BlockPos> snapshotChunkPositionsForLighting(LevelChunk chunk) {
        Level level = chunk.getLevel();
        long chunkKey = chunk.getPos().toLong();
        if (level instanceof ServerLevel sl) {
            EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(sl.dimension());
            return (data == null || data.isEmpty()) ? List.of() : data.snapshotChunkPositions(chunkKey);
        }
        synchronized (EssenceLogManager.class) {
            Long2ObjectOpenHashMap<EssenceLogEntry> map = CLIENT_CHUNKS.get(chunkKey);
            if (map == null || map.isEmpty()) return List.of();
            List<BlockPos> out = new ArrayList<>(map.size());
            for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
                out.add(BlockPos.of(e.getLongKey()));
            }
            return out;
        }
    }

    public static boolean isPreservingWaypointAt(BlockPos pos) {
        BlockPos preserved = PRESERVING_WAYPOINT_POS.get();
        return preserved != null && preserved.equals(pos);
    }

    // ==================== Mutation & Sync API ====================

    public static boolean setEssenceLogged(Level level, BlockPos pos, EssenceLogEntry entry, boolean syncToClients) {
        if (level instanceof ServerLevel sl) {
            EssenceLoggedWorldData data = getServerData(sl);
            data.put(pos, entry);
            ChunkPos cp = new ChunkPos(pos);
            trackActiveChunk(sl, cp);
            if (entry.isEnderPearlEssence()) {
                EssenceWaypointData.get(sl.getServer()).ensureWaypoint(sl, pos);
            }
            sl.getChunkSource().getLightEngine().checkBlock(pos);
            sl.scheduleTick(pos, ModFluids.ESSENCE_SOURCE.get(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
            EssenceFluid.propagateBoundDataFromSource(sl, pos, entry.boundBlockId(), entry.boundItemId(), entry.boundExtraNbt());
            if (syncToClients) {
                ModNetworking.sendToTrackingChunk(sl, cp, new EssenceLoggedBlockSyncPacket(pos.immutable(), entry));
            }
            return true;
        }
        applyClientBlockSync(level, pos, entry);
        return true;
    }

    @Nullable
    public static EssenceLogEntry removeEssenceLogged(Level level, BlockPos pos, boolean removeWaypoint, boolean syncToClients) {
        if (level instanceof ServerLevel sl) {
            EssenceLoggedWorldData data = getServerData(sl);
            EssenceLogEntry removed = data.remove(pos);
            if (removed == null) {
                return null;
            }
            ChunkPos cp = new ChunkPos(pos);
            if (!data.hasChunk(cp.toLong())) {
                untrackActiveChunk(sl, cp);
            }
            clearClockCache(sl, pos);
            if (removeWaypoint && removed.isEnderPearlEssence() && !isPreservingWaypointAt(pos)) {
                EssenceWaypointData.get(sl.getServer()).removeAt(sl.dimension().location(), pos);
            }
            sl.getChunkSource().getLightEngine().checkBlock(pos);
            BlockState state = level.getBlockState(pos);
            sl.updateNeighborsAt(pos, state.getBlock());
            for (Direction dir : Direction.values()) {
                BlockPos adj = pos.relative(dir);
                if (sl.getFluidState(adj).getFluidType() == ModFluids.ESSENCE_FLUID_TYPE.get()) {
                    sl.scheduleTick(adj, sl.getFluidState(adj).getType(), ModFluids.ESSENCE_SOURCE.get().getTickDelay(sl));
                }
            }
            if (syncToClients) {
                ModNetworking.sendToTrackingChunk(sl, cp, new EssenceLoggedBlockSyncPacket(pos.immutable(), null));
            }
            return removed;
        }
        EssenceLogEntry existing = getEntry(level, pos);
        applyClientBlockSync(level, pos, null);
        return existing;
    }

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
            setEssenceLogged(level, pos, entry, false);
        }

        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1.0F, 1.15F);
        level.playSound(player, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.7F, 1.25F);
        return true;
    }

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
        return existing.toBucketStack();
    }

    // ==================== Chunk Lifecycle & Sync ====================

    public static void onServerLevelLoad(ServerLevel level) {
        SERVER_DATA_CACHE.put(level.dimension(), EssenceLoggedWorldData.get(level));
    }

    public static void onServerChunkLoad(ServerLevel level, LevelChunk chunk) {
        EssenceLoggedWorldData data = getServerData(level);
        if (data.hasChunk(chunk.getPos().toLong())) {
            trackActiveChunk(level, chunk.getPos());
        }
    }

    public static void onServerChunkUnload(ServerLevel level, LevelChunk chunk) {
        untrackActiveChunk(level, chunk.getPos());
        EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(level.dimension());
        if (data != null) {
            for (BlockPos pos : data.snapshotChunkPositions(chunk.getPos().toLong())) {
                clearClockCache(level, pos);
            }
        }
    }

    public static void onChunkWatched(ServerPlayer player, ServerLevel level, ChunkPos chunkPos) {
        EssenceLoggedWorldData data = getServerData(level);
        Map<BlockPos, EssenceLogEntry> snapshot = data.snapshotChunkMap(chunkPos.toLong());
        if (!snapshot.isEmpty()) {
            ModNetworking.sendToPlayer(player, new EssenceLoggedChunkSyncPacket(chunkPos.x, chunkPos.z, snapshot));
        }
    }

    public static void clearAllServerCaches() {
        SERVER_DATA_CACHE.clear();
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

    // ==================== Server Ticking ====================

    public static void tickServerLevel(ServerLevel level) {
        Set<ChunkPos> activeChunks = ACTIVE_SERVER_CHUNKS.get(level.dimension());
        if (activeChunks == null || activeChunks.isEmpty()) {
            return;
        }
        EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(level.dimension());
        if (data == null || data.isEmpty()) {
            activeChunks.clear();
            return;
        }

        long now = level.getGameTime();
        for (ChunkPos chunkPos : List.copyOf(activeChunks)) {
            if (!level.hasChunk(chunkPos.x, chunkPos.z)) {
                activeChunks.remove(chunkPos);
                continue;
            }
            List<Map.Entry<BlockPos, EssenceLogEntry>> entries = data.snapshotChunkEntries(chunkPos.toLong());
            if (entries.isEmpty()) {
                activeChunks.remove(chunkPos);
                continue;
            }

            for (Map.Entry<BlockPos, EssenceLogEntry> pair : entries) {
                BlockPos pos = pair.getKey();
                EssenceLogEntry entry = pair.getValue();

                BlockState state = level.getBlockState(pos);
                if (!EssenceLogHelper.canStayEssenceLogged(state)) {
                    removeEssenceLogged(level, pos, true, true);
                    continue;
                }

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

    public static void tickPlayerContact(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        Set<ChunkPos> activeChunks = ACTIVE_SERVER_CHUNKS.get(level.dimension());
        if (activeChunks == null || activeChunks.isEmpty()) {
            return;
        }
        EssenceLoggedWorldData data = SERVER_DATA_CACHE.get(level.dimension());
        if (data == null || data.isEmpty()) {
            return;
        }

        AABB box = player.getBoundingBox();
        int minX = (int) Math.floor(box.minX);
        int maxX = (int) Math.floor(box.maxX);
        int minY = (int) Math.floor(box.minY);
        int maxY = (int) Math.floor(box.maxY);
        int minZ = (int) Math.floor(box.minZ);
        int maxZ = (int) Math.floor(box.maxZ);

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                long chunkKey = ChunkPos.asLong(x >> 4, z >> 4);
                if (!data.hasChunk(chunkKey)) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    EssenceLogEntry entry = data.get(chunkKey, BlockPos.asLong(x, y, z));
                    if (entry != null) {
                        BlockPos hitPos = new BlockPos(x, y, z);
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
