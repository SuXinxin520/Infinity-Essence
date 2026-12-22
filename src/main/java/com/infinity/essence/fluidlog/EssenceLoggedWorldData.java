package com.infinity.essence.fluidlog;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-dimension SavedData storing all Essence-logged vanilla waterloggable blocks,
 * indexed by ChunkPos.asLong(cx, cz) -> BlockPos.asLong(x, y, z) for O(1) lookup.
 */
public class EssenceLoggedWorldData extends SavedData {

    private static final String DATA_NAME = "infinity_essence_logged_blocks";
    private static final String TAG_ENTRIES = "Entries";
    private static final String TAG_POS = "Pos";

    private final Long2ObjectOpenHashMap<Long2ObjectOpenHashMap<EssenceLogEntry>> byChunk = new Long2ObjectOpenHashMap<>();

    public static EssenceLoggedWorldData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(EssenceLoggedWorldData::load, EssenceLoggedWorldData::new, DATA_NAME);
    }

    public synchronized boolean isEmpty() {
        return byChunk.isEmpty();
    }

    public synchronized boolean hasChunk(long chunkKey) {
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        return map != null && !map.isEmpty();
    }

    @Nullable
    public synchronized EssenceLogEntry get(long chunkKey, long posLong) {
        if (byChunk.isEmpty()) {
            return null;
        }
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        return map != null ? map.get(posLong) : null;
    }

    public synchronized void put(BlockPos pos, EssenceLogEntry entry) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        byChunk.computeIfAbsent(chunkKey, k -> new Long2ObjectOpenHashMap<>()).put(pos.asLong(), entry);
        setDirty();
    }

    @Nullable
    public synchronized EssenceLogEntry remove(BlockPos pos) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        if (map == null) {
            return null;
        }
        EssenceLogEntry removed = map.remove(pos.asLong());
        if (removed != null) {
            if (map.isEmpty()) {
                byChunk.remove(chunkKey);
            }
            setDirty();
        }
        return removed;
    }

    public synchronized Map<BlockPos, EssenceLogEntry> snapshotChunkMap(long chunkKey) {
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        if (map == null || map.isEmpty()) {
            return Map.of();
        }
        Map<BlockPos, EssenceLogEntry> out = new HashMap<>(map.size());
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
            out.put(BlockPos.of(e.getLongKey()), e.getValue());
        }
        return out;
    }

    public synchronized List<BlockPos> snapshotChunkPositions(long chunkKey) {
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        List<BlockPos> out = new ArrayList<>(map.size());
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
            out.add(BlockPos.of(e.getLongKey()));
        }
        return out;
    }

    public synchronized List<Map.Entry<BlockPos, EssenceLogEntry>> snapshotChunkEntries(long chunkKey) {
        Long2ObjectOpenHashMap<EssenceLogEntry> map = byChunk.get(chunkKey);
        if (map == null || map.isEmpty()) {
            return List.of();
        }
        List<Map.Entry<BlockPos, EssenceLogEntry>> out = new ArrayList<>(map.size());
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
            out.add(Map.entry(BlockPos.of(e.getLongKey()), e.getValue()));
        }
        return out;
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Long2ObjectOpenHashMap<EssenceLogEntry> map : byChunk.values()) {
            for (Long2ObjectMap.Entry<EssenceLogEntry> e : map.long2ObjectEntrySet()) {
                CompoundTag item = e.getValue().saveToTag();
                item.putLong(TAG_POS, e.getLongKey());
                list.add(item);
            }
        }
        tag.put(TAG_ENTRIES, list);
        return tag;
    }

    private static EssenceLoggedWorldData load(CompoundTag tag) {
        EssenceLoggedWorldData data = new EssenceLoggedWorldData();
        if (!tag.contains(TAG_ENTRIES, Tag.TAG_LIST)) {
            return data;
        }
        ListTag list = tag.getList(TAG_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.contains(TAG_POS, Tag.TAG_LONG)) {
                continue;
            }
            long posLong = item.getLong(TAG_POS);
            BlockPos pos = BlockPos.of(posLong);
            long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            data.byChunk.computeIfAbsent(chunkKey, k -> new Long2ObjectOpenHashMap<>())
                    .put(posLong, EssenceLogEntry.loadFromTag(item));
        }
        return data;
    }
}
