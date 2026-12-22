package com.infinity.essence.fluidlog;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.common.util.INBTSerializable;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Per-chunk NeoForge attachment storing all Essence-logged vanilla waterloggable blocks in that chunk.
 * Uses a fastutil primitive long-keyed map (packed BlockPos) for near-zero GC and O(1) lookup inside getFluidState.
 */
public class EssenceLoggedChunkData implements INBTSerializable<CompoundTag> {

    private static final String TAG_ENTRIES = "Entries";
    private static final String TAG_POS = "Pos";

    private final Long2ObjectOpenHashMap<EssenceLogEntry> entries = new Long2ObjectOpenHashMap<>();

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean contains(long packedPos) {
        return entries.containsKey(packedPos);
    }

    @Nullable
    public synchronized EssenceLogEntry get(long packedPos) {
        return entries.get(packedPos);
    }

    @Nullable
    public synchronized EssenceLogEntry get(BlockPos pos) {
        return entries.get(pos.asLong());
    }

    @Nullable
    public synchronized EssenceLogEntry put(BlockPos pos, EssenceLogEntry entry) {
        return entries.put(pos.asLong(), entry);
    }

    @Nullable
    public synchronized EssenceLogEntry remove(BlockPos pos) {
        return entries.remove(pos.asLong());
    }

    public synchronized void clear() {
        entries.clear();
    }

    public synchronized void replaceAll(Map<BlockPos, EssenceLogEntry> incoming) {
        entries.clear();
        for (Map.Entry<BlockPos, EssenceLogEntry> e : incoming.entrySet()) {
            entries.put(e.getKey().asLong(), e.getValue());
        }
    }

    public synchronized List<Map.Entry<BlockPos, EssenceLogEntry>> snapshotEntries() {
        List<Map.Entry<BlockPos, EssenceLogEntry>> list = new ArrayList<>(entries.size());
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : entries.long2ObjectEntrySet()) {
            list.add(Map.entry(BlockPos.of(e.getLongKey()), e.getValue()));
        }
        return list;
    }

    public synchronized List<BlockPos> snapshotPositionsInSection(int sectionY) {
        List<BlockPos> result = null;
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : entries.long2ObjectEntrySet()) {
            long packed = e.getLongKey();
            int y = BlockPos.getY(packed);
            if ((y >> 4) == sectionY) {
                if (result == null) {
                    result = new ArrayList<>(4);
                }
                result.add(BlockPos.of(packed));
            }
        }
        return result != null ? result : List.of();
    }

    public synchronized List<BlockPos> snapshotAllPositions() {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<BlockPos> result = new ArrayList<>(entries.size());
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : entries.long2ObjectEntrySet()) {
            result.add(BlockPos.of(e.getLongKey()));
        }
        return result;
    }

    @Override
    public synchronized CompoundTag serializeNBT(HolderLookup.Provider provider) {
        CompoundTag root = new CompoundTag();
        if (entries.isEmpty()) {
            return root;
        }
        ListTag list = new ListTag();
        for (Long2ObjectMap.Entry<EssenceLogEntry> e : entries.long2ObjectEntrySet()) {
            CompoundTag item = e.getValue().saveToTag();
            item.putLong(TAG_POS, e.getLongKey());
            list.add(item);
        }
        root.put(TAG_ENTRIES, list);
        return root;
    }

    @Override
    public synchronized void deserializeNBT(HolderLookup.Provider provider, CompoundTag nbt) {
        entries.clear();
        if (!nbt.contains(TAG_ENTRIES, Tag.TAG_LIST)) {
            return;
        }
        ListTag list = nbt.getList(TAG_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.contains(TAG_POS, Tag.TAG_LONG)) {
                continue;
            }
            long posLong = item.getLong(TAG_POS);
            entries.put(posLong, EssenceLogEntry.loadFromTag(item));
        }
    }
}
