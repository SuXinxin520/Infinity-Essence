package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceCrystalBlock;
import com.infinity.essence.block.EssenceLiquidBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModBlocks {

    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, InfinityEssenceMod.MODID);

    public static final RegistryObject<LiquidBlock> ESSENCE_FLUID_BLOCK = BLOCKS.register("essence_fluid",
            () -> new EssenceLiquidBlock(
                    ModFluids.ESSENCE_SOURCE,
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.COLOR_MAGENTA)
                            .replaceable()
                            .noCollission()
                            .strength(100.0F)
                            .pushReaction(PushReaction.DESTROY)
                            .noLootTable()
                            .liquid()
                            .lightLevel(state -> 14)
            ));

    public static final RegistryObject<Block> ESSENCE_CRYSTAL_BLOCK = BLOCKS.register("essence_crystal",
            () -> new EssenceCrystalBlock(
                    BlockBehaviour.Properties.of()
                            .mapColor(MapColor.COLOR_MAGENTA)
                            .strength(1.2F, 3.0F)
                            .sound(SoundType.AMETHYST)
                            .noOcclusion()
                            .lightLevel(state -> 12)
                            .isViewBlocking((state, level, pos) -> false)
                            .isSuffocating((state, level, pos) -> false)
            ));

    public static void register(IEventBus eventBus) {
        BLOCKS.register(eventBus);
    }
}
