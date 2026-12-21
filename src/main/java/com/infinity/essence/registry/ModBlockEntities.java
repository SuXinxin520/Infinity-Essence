package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ModBlockEntities {

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, InfinityEssenceMod.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EssenceFluidBlockEntity>> ESSENCE_FLUID_BE =
            BLOCK_ENTITIES.register("essence_fluid",
                    () -> BlockEntityType.Builder.of(
                            EssenceFluidBlockEntity::new,
                            ModBlocks.ESSENCE_FLUID_BLOCK.get()
                    ).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EssenceCrystalBlockEntity>> ESSENCE_CRYSTAL_BE =
            BLOCK_ENTITIES.register("essence_crystal",
                    () -> BlockEntityType.Builder.of(
                            EssenceCrystalBlockEntity::new,
                            ModBlocks.ESSENCE_CRYSTAL_BLOCK.get()
                    ).build(null));

    public static void register(IEventBus eventBus) {
        BLOCK_ENTITIES.register(eventBus);
    }
}
