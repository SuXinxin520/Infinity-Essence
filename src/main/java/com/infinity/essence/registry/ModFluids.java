package com.infinity.essence.registry;

import com.infinity.essence.InfinityEssenceMod;
import com.infinity.essence.block.EssenceFluidBlockEntity;
import com.infinity.essence.block.EssenceLiquidBlock;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.fluid.EssenceFluid;
import com.infinity.essence.fluidlog.EssenceLogEntry;
import com.infinity.essence.fluidlog.EssenceLogManager;
import com.infinity.essence.util.EssenceVisuals;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.SoundActions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fluids.FluidInteractionRegistry;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.ForgeFlowingFluid;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3f;

import java.util.function.Consumer;

public class ModFluids {

    public static final DeferredRegister<FluidType> FLUID_TYPES =
            DeferredRegister.create(ForgeRegistries.Keys.FLUID_TYPES, InfinityEssenceMod.MODID);

    public static final DeferredRegister<Fluid> FLUIDS =
            DeferredRegister.create(ForgeRegistries.FLUIDS, InfinityEssenceMod.MODID);

    private static final ResourceLocation STILL_TEXTURE =
            new ResourceLocation(InfinityEssenceMod.MODID, "block/essence_still");
    private static final ResourceLocation FLOWING_TEXTURE =
            new ResourceLocation(InfinityEssenceMod.MODID, "block/essence_flow");

    public static final RegistryObject<FluidType> ESSENCE_FLUID_TYPE = FLUID_TYPES.register("essence",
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

                @Override
                public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
                    consumer.accept(new IClientFluidTypeExtensions() {
                        @Override
                        public ResourceLocation getStillTexture() {
                            return STILL_TEXTURE;
                        }

                        @Override
                        public ResourceLocation getFlowingTexture() {
                            return FLOWING_TEXTURE;
                        }

                        @Override
                        public int getTintColor() {
                            return EssenceVisuals.getDefaultFluidTint();
                        }

                        @Override
                        public int getTintColor(FluidState state, BlockAndTintGetter getter, BlockPos pos) {
                            return EssenceVisuals.getWorldFluidTint(pos);
                        }

                        @Override
                        public @NotNull Vector3f modifyFogColor(Camera camera, float partialTick, ClientLevel level,
                                                                int renderDistance, float darkenWorldAmount, Vector3f fluidFogColor) {
                            return EssenceVisuals.getFogColor();
                        }

                        @Override
                        public void modifyFogRender(Camera camera, FogRenderer.FogMode mode, float renderDistance,
                                                    float partialTick, float nearDistance, float farDistance, FogShape shape) {
                            RenderSystem.setShaderFogStart(0.25f);
                            RenderSystem.setShaderFogEnd(10.0f);
                            RenderSystem.setShaderFogShape(FogShape.SPHERE);
                        }
                    });
                }
            });

    public static final RegistryObject<FlowingFluid> ESSENCE_SOURCE = FLUIDS.register("essence_source",
            () -> new EssenceFluid.Source(essenceFluidProperties()));

    public static final RegistryObject<FlowingFluid> ESSENCE_FLOWING = FLUIDS.register("essence_flowing",
            () -> new EssenceFluid.Flowing(essenceFluidProperties()));

    private static ForgeFlowingFluid.Properties essenceFluidProperties() {
        return new ForgeFlowingFluid.Properties(ESSENCE_FLUID_TYPE, ESSENCE_SOURCE, ESSENCE_FLOWING)
                .slopeFindDistance(2)
                .levelDecreasePerBlock(2)
                .tickRate(30)
                .block(ModBlocks.ESSENCE_FLUID_BLOCK)
                .bucket(ModItems.BLANK_ESSENCE_BUCKET);
    }

    public static void registerFluidInteractions() {
        FluidInteractionRegistry.addInteraction(
                ForgeMod.WATER_TYPE.get(),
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
