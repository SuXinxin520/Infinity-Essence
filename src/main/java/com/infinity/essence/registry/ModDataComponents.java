package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.data.EssenceEntry;
import com.mojang.serialization.Codec;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

public class ModDataComponents {

    public static final DeferredRegister.DataComponents DATA_COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, InfinityEssenceMod.MODID);

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ResourceLocation>> BOUND_BLOCK =
            DATA_COMPONENTS.registerComponentType("bound_block", builder -> builder
                    .persistent(ResourceLocation.CODEC)
                    .networkSynchronized(ResourceLocation.STREAM_CODEC));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ResourceLocation>> BOUND_ITEM =
            DATA_COMPONENTS.registerComponentType("bound_item", builder -> builder
                    .persistent(ResourceLocation.CODEC)
                    .networkSynchronized(ResourceLocation.STREAM_CODEC));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<CompoundTag>> BOUND_EXTRA_NBT =
            DATA_COMPONENTS.registerComponentType("bound_extra_nbt", builder -> builder
                    .persistent(CompoundTag.CODEC)
                    .networkSynchronized(ByteBufCodecs.COMPOUND_TAG));

    // --- Fused & Ultimate Essence Bucket components ---

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<List<EssenceEntry>>> FUSED_ENTRIES =
            DATA_COMPONENTS.registerComponentType("fused_entries", builder -> builder
                    .persistent(EssenceEntry.LIST_CODEC)
                    .networkSynchronized(EssenceEntry.LIST_STREAM_CODEC));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<EssenceEntry>> FUSED_SELECTED =
            DATA_COMPONENTS.registerComponentType("fused_selected", builder -> builder
                    .persistent(EssenceEntry.CODEC)
                    .networkSynchronized(EssenceEntry.STREAM_CODEC));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<String>> FUSED_SORT_MODE =
            DATA_COMPONENTS.registerComponentType("fused_sort_mode", builder -> builder
                    .persistent(Codec.STRING)
                    .networkSynchronized(ByteBufCodecs.STRING_UTF8));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Boolean>> FUSED_EMPTY =
            DATA_COMPONENTS.registerComponentType("fused_empty", builder -> builder
                    .persistent(Codec.BOOL)
                    .networkSynchronized(ByteBufCodecs.BOOL));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<List<ResourceLocation>>> FUSED_POURED_IDS =
            DATA_COMPONENTS.registerComponentType("fused_poured_ids", builder -> builder
                    .persistent(ResourceLocation.CODEC.listOf())
                    .networkSynchronized(ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list())));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<List<ResourceLocation>>> FUSED_FAVORITE_IDS =
            DATA_COMPONENTS.registerComponentType("fused_favorite_ids", builder -> builder
                    .persistent(ResourceLocation.CODEC.listOf())
                    .networkSynchronized(ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list())));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Boolean>> SOUL_BOUND =
            DATA_COMPONENTS.registerComponentType("soul_bound", builder -> builder
                    .persistent(Codec.BOOL)
                    .networkSynchronized(ByteBufCodecs.BOOL));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Boolean>> EMPTY_VOID_MODE =
            DATA_COMPONENTS.registerComponentType("empty_void_mode", builder -> builder
                    .persistent(Codec.BOOL)
                    .networkSynchronized(ByteBufCodecs.BOOL));

    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Boolean>> PRISTINE =
            DATA_COMPONENTS.registerComponentType("pristine", builder -> builder
                    .persistent(Codec.BOOL)
                    .networkSynchronized(ByteBufCodecs.BOOL));

    public static void register(IEventBus eventBus) {
        DATA_COMPONENTS.register(eventBus);
    }
}
