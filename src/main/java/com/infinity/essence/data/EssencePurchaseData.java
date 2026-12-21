package com.infinity.essence.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * World-persisted independent per-player counters for:
 * 1. Buy count (/essence buy with Lava Bucket)
 * 2. Copy count (/essence copy with Bound Essence Bucket)
 * 3. Unbind count (/essence unbind with Bound Essence Bucket)
 */
public class EssencePurchaseData extends SavedData {

    public enum CounterType {
        BUY,
        COPY,
        UNBIND
    }

    private static final String DATA_NAME = "infinity_essence_purchases";
    private static final String TAG_BUY_COUNTS = "PurchaseCounts"; // backward-compatible key!
    private static final String TAG_COPY_COUNTS = "CopyCounts";
    private static final String TAG_UNBIND_COUNTS = "UnbindCounts";

    private static final Factory<EssencePurchaseData> FACTORY = new Factory<>(
            EssencePurchaseData::new,
            EssencePurchaseData::load
    );

    private final Map<UUID, Integer> buyCounts = new HashMap<>();
    private final Map<UUID, Integer> copyCounts = new HashMap<>();
    private final Map<UUID, Integer> unbindCounts = new HashMap<>();

    public static EssencePurchaseData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    private Map<UUID, Integer> mapFor(CounterType type) {
        return switch (type) {
            case BUY -> buyCounts;
            case COPY -> copyCounts;
            case UNBIND -> unbindCounts;
        };
    }

    public int getCount(UUID playerId, CounterType type) {
        return mapFor(type).getOrDefault(playerId, 0);
    }

    public int incrementCount(UUID playerId, CounterType type) {
        Map<UUID, Integer> map = mapFor(type);
        int next = map.getOrDefault(playerId, 0) + 1;
        map.put(playerId, next);
        setDirty();
        return next;
    }

    public void resetCount(UUID playerId, CounterType type) {
        if (mapFor(type).remove(playerId) != null) {
            setDirty();
        }
    }

    public void resetAllCounts(UUID playerId) {
        boolean changed = buyCounts.remove(playerId) != null;
        changed |= copyCounts.remove(playerId) != null;
        changed |= unbindCounts.remove(playerId) != null;
        if (changed) {
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put(TAG_BUY_COUNTS, writeMap(buyCounts));
        tag.put(TAG_COPY_COUNTS, writeMap(copyCounts));
        tag.put(TAG_UNBIND_COUNTS, writeMap(unbindCounts));
        return tag;
    }

    private static CompoundTag writeMap(Map<UUID, Integer> map) {
        CompoundTag sub = new CompoundTag();
        for (Map.Entry<UUID, Integer> entry : map.entrySet()) {
            sub.putInt(entry.getKey().toString(), entry.getValue());
        }
        return sub;
    }

    private static EssencePurchaseData load(CompoundTag tag, HolderLookup.Provider registries) {
        EssencePurchaseData data = new EssencePurchaseData();
        readMap(tag.getCompound(TAG_BUY_COUNTS), data.buyCounts);
        readMap(tag.getCompound(TAG_COPY_COUNTS), data.copyCounts);
        readMap(tag.getCompound(TAG_UNBIND_COUNTS), data.unbindCounts);
        return data;
    }

    private static void readMap(CompoundTag sub, Map<UUID, Integer> target) {
        for (String key : sub.getAllKeys()) {
            try {
                UUID uuid = UUID.fromString(key);
                target.put(uuid, Math.max(0, sub.getInt(key)));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }
}
