package com.infinity.essence.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Persists global world-scoped state in overworld SavedData.
 */
public class EssenceWorldState extends SavedData {

    private static final String DATA_NAME = "infinity_essence_state";
    private static final String TAG_COMPLETED = "Completed";
    private static final String TAG_USED_PLAYERS = "UsedPlayers";
    private static final long PROGRESS_TIMEOUT_TICKS = 6000L; // 5 minutes

    private boolean globalCompleted = false;
    private final Set<UUID> usedSurvivalUltimatePlayers = new HashSet<>();

    private record AttemptProgress(int count, long lastTick, UUID lastItemA, UUID lastItemB) {}

    private final Map<UUID, AttemptProgress> attempts = new HashMap<>();

    public static EssenceWorldState get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                new Factory<>(EssenceWorldState::new, EssenceWorldState::load),
                DATA_NAME
        );
    }

    public static EssenceWorldState load(CompoundTag tag, HolderLookup.Provider registries) {
        EssenceWorldState state = new EssenceWorldState();
        state.globalCompleted = tag.getBoolean(TAG_COMPLETED);
        if (tag.contains(TAG_USED_PLAYERS, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_USED_PLAYERS, Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                try {
                    state.usedSurvivalUltimatePlayers.add(UUID.fromString(list.getString(i)));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return state;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean(TAG_COMPLETED, globalCompleted);
        ListTag list = new ListTag();
        for (UUID id : usedSurvivalUltimatePlayers) {
            list.add(StringTag.valueOf(id.toString()));
        }
        tag.put(TAG_USED_PLAYERS, list);
        return tag;
    }

    public boolean isGlobalCompleted() {
        return globalCompleted;
    }

    public void markSurvivalUltimateUsed(UUID playerId) {
        if (usedSurvivalUltimatePlayers.add(playerId)) {
            attempts.remove(playerId);
            setDirty();
        }
    }

    public boolean hasUsedSurvivalUltimate(UUID playerId) {
        return usedSurvivalUltimatePlayers.contains(playerId);
    }

    /**
     * Records a distinct drop pair by {@code playerId}. Requires 3 distinct drops by the same player
     * within {@link #PROGRESS_TIMEOUT_TICKS} of the previous drop, and succeeds at most once per world.
     */
    public boolean recordAttemptAndCheckComplete(UUID playerId, long gameTime, UUID itemAId, UUID itemBId) {
        if (globalCompleted || usedSurvivalUltimatePlayers.contains(playerId)) {
            return false;
        }
        AttemptProgress prev = attempts.get(playerId);
        if (prev != null) {
            if (itemAId.equals(prev.lastItemA()) || itemBId.equals(prev.lastItemB())) {
                return false;
            }
        }

        int nextCount;
        if (prev == null || (gameTime - prev.lastTick()) > PROGRESS_TIMEOUT_TICKS) {
            nextCount = 1;
        } else {
            nextCount = prev.count() + 1;
        }

        if (nextCount >= 3) {
            globalCompleted = true;
            attempts.clear();
            setDirty();
            return true;
        }

        attempts.put(playerId, new AttemptProgress(nextCount, gameTime, itemAId, itemBId));
        return false;
    }
}
