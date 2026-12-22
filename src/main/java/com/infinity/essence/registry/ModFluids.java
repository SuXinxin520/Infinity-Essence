package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.common.SoundActions;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidInteractionRegistry;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

public class ModFluids {

    public static final DeferredRegister<FluidType> FLUID_TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, InfinityEssenceMod.MODID);

    public static final DeferredRegister<Fluid> FLUIDS =
            DeferredRegister.create(Registries.FLUID, InfinityEssenceMod.MODID);

    public static final DeferredHolder<FluidType, FluidType> ESSENCE_FLUID_TYPE = FLUID_TYPES.register("essence",
            () -> new FluidType(FluidType.Properties.create()
                    .descriptionId("fluid.infinity_essence.essence")
                    .lightLevel(14)
                    .density(2000)
                    .viscosity(4500)
                    .temperature(300)
                    .canSwim(true)
                    .canDrown(false)
                    .canPushEntity(true)
                    .canExtinguish(true)
                    .supportsBoating(false)
                    .sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL)
                    .sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY)
                    .sound(SoundActions.FLUID_VAPORIZE, SoundEvents.AMETHYST_BLOCK_CHIME)
            ) {
                @Override
                public boolean canHydrate(FluidState state, BlockGetter getter, BlockPos pos, BlockState source, BlockPos sourcePos) {
                    if (!ModConfigs.enableBoneMealEssenceEffect || !state.isSource()) {
                        return false;
                    }
                    if (getter.getBlockEntity(pos) instanceof EssenceFluidBlockEntity be && be.isBoneMealEssence()) {
                        return true;
                    }
                    EssenceLogEntry logged = EssenceLogManager.getEntry(getter, pos);
                    return logged != null && logged.isBoneMealEssence();
                }
            });

    public static final DeferredHolder<Fluid, FlowingFluid> ESSENCE_SOURCE = FLUIDS.register("essence_source",
            () -> new EssenceFluid.Source(essenceFluidProperties()));

    public static final DeferredHolder<Fluid, FlowingFluid> ESSENCE_FLOWING = FLUIDS.register("essence_flowing",
            () -> new EssenceFluid.Flowing(essenceFluidProperties()));

    private static BaseFlowingFluid.Properties essenceFluidProperties() {
        return new BaseFlowingFluid.Properties(ESSENCE_FLUID_TYPE, ESSENCE_SOURCE, ESSENCE_FLOWING)
                .slopeFindDistance(2)
                .levelDecreasePerBlock(2)
                .tickRate(30)
                .block(ModBlocks.ESSENCE_FLUID_BLOCK)
                .bucket(ModItems.BLANK_ESSENCE_BUCKET);
    }

    /**
     * Registers bidirectional fluid interactions so BOTH directions generate:
     * 1. Essence flowing into Water (handled by EssenceLiquidBlock + FluidInteractionRegistry)
     * 2. Water flowing into/next to Essence (handled here on NeoForgeMod.WATER_TYPE, converting
     *    flowing Water into the bound block/crystal/drop while keeping Essence & Water sources safe!)
     */
    public static void registerFluidInteractions() {
        FluidInteractionRegistry.addInteraction(
                NeoForgeMod.WATER_TYPE.value(),
                new FluidInteractionRegistry.InteractionInformation(
                        (level, currentPos, relativePos, currentState) ->
                                !level.isClientSide
                                        && !currentState.isSource()
                                        && level.getFluidState(relativePos).getFluidType() == ESSENCE_FLUID_TYPE.get(),
                        (level, currentPos, relativePos, currentState) ->
                                EssenceLiquidBlock.reactFromWaterSide(level, currentPos, relativePos)
                )
        );
    }

    public static void register(IEventBus eventBus) {
        FLUID_TYPES.register(eventBus);
        FLUIDS.register(eventBus);
    }
}
