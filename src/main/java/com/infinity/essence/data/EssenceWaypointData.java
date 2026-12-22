package com.infinity.essence.data;

import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * World-persisted registry of placed Ender Pearl Essence source blocks acting as Waystone-like warp points.
 */
public class EssenceWaypointData extends SavedData {

    private static final String DATA_NAME = "infinity_essence_waypoints";
    private static final String TAG_WAYPOINTS = "Waypoints";
    private static final String TAG_NEXT_INDEX = "NextIndex";

    public record WaypointEntry(
            UUID id,
            ResourceLocation dimension,
            BlockPos pos,
            String name
    ) {}

    private static final Factory<EssenceWaypointData> FACTORY = new Factory<>(
            EssenceWaypointData::new,
            EssenceWaypointData::load
    );

    private final Map<UUID, WaypointEntry> waypoints = new LinkedHashMap<>();
    private int nextIndex = 1;

    public static EssenceWaypointData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public WaypointEntry ensureWaypoint(ServerLevel level, BlockPos pos) {
        ResourceLocation dim = level.dimension().location();
        for (WaypointEntry entry : waypoints.values()) {
            if (entry.dimension().equals(dim) && entry.pos().equals(pos)) {
                return entry;
            }
        }
        UUID id = UUID.randomUUID();
        String defaultName = defaultNameFor(dim, pos, nextIndex++);
        WaypointEntry created = new WaypointEntry(id, dim, pos.immutable(), defaultName);
        waypoints.put(id, created);
        setDirty();
        return created;
    }

    @Nullable
    public WaypointEntry getById(UUID id) {
        return waypoints.get(id);
    }

    public boolean rename(UUID id, String newName) {
        WaypointEntry existing = waypoints.get(id);
        if (existing == null) {
            return false;
        }
        String trimmed = newName == null ? "" : newName.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (trimmed.length() > 32) {
            trimmed = trimmed.substring(0, 32);
        }
        waypoints.put(id, new WaypointEntry(existing.id(), existing.dimension(), existing.pos(), trimmed));
        setDirty();
        return true;
    }

    public boolean removeAt(ResourceLocation dimension, BlockPos pos) {
        boolean removed = false;
        Iterator<Map.Entry<UUID, WaypointEntry>> it = waypoints.entrySet().iterator();
        while (it.hasNext()) {
            WaypointEntry entry = it.next().getValue();
            if (entry.dimension().equals(dimension) && entry.pos().equals(pos)) {
                it.remove();
                removed = true;
            }
        }
        if (removed) {
            setDirty();
        }
        return removed;
    }

    public boolean removeById(UUID id) {
        if (waypoints.remove(id) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /**
     * Moves a waypoint up (delta < 0) or down (delta > 0) in the persisted list order.
     */
    public boolean move(UUID id, int delta) {
        if (delta == 0 || !waypoints.containsKey(id) || waypoints.size() <= 1) {
            return false;
        }
        List<Map.Entry<UUID, WaypointEntry>> ordered = new ArrayList<>(waypoints.entrySet());
        int idx = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getKey().equals(id)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return false;
        }
        int step = Integer.compare(delta, 0);
        int targetIdx = Math.max(0, Math.min(ordered.size() - 1, idx + step));
        if (targetIdx == idx) {
            return false;
        }
        Map.Entry<UUID, WaypointEntry> moved = ordered.remove(idx);
        ordered.add(targetIdx, moved);
        waypoints.clear();
        for (Map.Entry<UUID, WaypointEntry> e : ordered) {
            waypoints.put(e.getKey(), e.getValue());
        }
        setDirty();
        return true;
    }

    /**
     * Returns all valid waypoints, pruning any in currently-loaded chunks whose source block is gone.
     */
    public List<WaypointEntry> getValidWaypoints(MinecraftServer server) {
        boolean changed = false;
        Iterator<Map.Entry<UUID, WaypointEntry>> it = waypoints.entrySet().iterator();
        while (it.hasNext()) {
            WaypointEntry entry = it.next().getValue();
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, entry.dimension());
            ServerLevel targetLevel = server.getLevel(key);
            if (targetLevel == null) {
                it.remove();
                changed = true;
                continue;
            }
            if (targetLevel.isLoaded(entry.pos()) && !isValidEnderPearlSource(targetLevel, entry.pos())) {
                it.remove();
                changed = true;
            }
        }
        if (changed) {
            setDirty();
        }
        return new ArrayList<>(waypoints.values());
    }

    public static boolean isValidEnderPearlSource(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.is(ModBlocks.ESSENCE_FLUID_BLOCK.get())) {
            return false;
        }
        if (!state.hasProperty(LiquidBlock.LEVEL) || state.getValue(LiquidBlock.LEVEL) != 0) {
            return false;
        }
        return level.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.isEnderPearlEssence();
    }

    private static String defaultNameFor(ResourceLocation dim, BlockPos pos, int index) {
        String dimLabel;
        if (Level.OVERWORLD.location().equals(dim)) {
            dimLabel = "主世界";
        } else if (Level.NETHER.location().equals(dim)) {
            dimLabel = "下界";
        } else if (Level.END.location().equals(dim)) {
            dimLabel = "末地";
        } else {
            dimLabel = dim.getPath();
        }
        return dimLabel + " #" + index + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(TAG_NEXT_INDEX, nextIndex);
        ListTag list = new ListTag();
        for (WaypointEntry entry : waypoints.values()) {
            CompoundTag item = new CompoundTag();
            item.putUUID("Id", entry.id());
            item.putString("Dimension", entry.dimension().toString());
            item.putInt("X", entry.pos().getX());
            item.putInt("Y", entry.pos().getY());
            item.putInt("Z", entry.pos().getZ());
            item.putString("Name", entry.name());
            list.add(item);
        }
        tag.put(TAG_WAYPOINTS, list);
        return tag;
    }

    private static EssenceWaypointData load(CompoundTag tag, HolderLookup.Provider registries) {
        EssenceWaypointData data = new EssenceWaypointData();
        data.nextIndex = Math.max(1, tag.getInt(TAG_NEXT_INDEX));
        ListTag list = tag.getList(TAG_WAYPOINTS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.hasUUID("Id") || !item.contains("Dimension")) {
                continue;
            }
            UUID id = item.getUUID("Id");
            ResourceLocation dim = ResourceLocation.tryParse(item.getString("Dimension"));
            if (dim == null) {
                continue;
            }
            BlockPos pos = new BlockPos(item.getInt("X"), item.getInt("Y"), item.getInt("Z"));
            String name = item.getString("Name");
            if (name.isBlank()) {
                name = defaultNameFor(dim, pos, data.nextIndex++);
            }
            data.waypoints.put(id, new WaypointEntry(id, dim, pos, name));
        }
        return data;
    }
}
