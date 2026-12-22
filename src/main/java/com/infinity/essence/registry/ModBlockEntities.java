package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlockEntity;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModBlockEntities {

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, InfinityEssenceMod.MODID);

    public static final RegistryObject<BlockEntityType<EssenceFluidBlockEntity>> ESSENCE_FLUID_BE =
            BLOCK_ENTITIES.register("essence_fluid",
                    () -> BlockEntityType.Builder.of(
                            EssenceFluidBlockEntity::new,
                            ModBlocks.ESSENCE_FLUID_BLOCK.get()
                    ).build(null));

    public static final RegistryObject<BlockEntityType<EssenceCrystalBlockEntity>> ESSENCE_CRYSTAL_BE =
            BLOCK_ENTITIES.register("essence_crystal",
                    () -> BlockEntityType.Builder.of(
                            EssenceCrystalBlockEntity::new,
                            ModBlocks.ESSENCE_CRYSTAL_BLOCK.get()
                    ).build(null));

    public static void register(IEventBus eventBus) {
        BLOCK_ENTITIES.register(eventBus);
    }
}
