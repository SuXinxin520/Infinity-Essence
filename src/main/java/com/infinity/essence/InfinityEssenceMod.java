package com.infinity.essence;

import com.infinity.essence.client.ClientBootstrap;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.registry.ModAttachments;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModCreativeTabs;
import com.infinity.essence.registry.ModDataComponents;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.registry.ModRecipeSerializers;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.capability.wrappers.FluidBucketWrapper;
import org.slf4j.Logger;

@Mod(InfinityEssenceMod.MODID)
public class InfinityEssenceMod {

    public static final String MODID = "infinity_essence";
    public static final Logger LOGGER = LogUtils.getLogger();

    public InfinityEssenceMod(IEventBus modEventBus, ModContainer modContainer) {
        ModDataComponents.register(modEventBus);
        ModAttachments.register(modEventBus);
        ModFluids.register(modEventBus);
        ModBlocks.register(modEventBus);
        ModBlockEntities.register(modEventBus);
        ModItems.register(modEventBus);
        ModRecipeSerializers.register(modEventBus);
        ModCreativeTabs.register(modEventBus);

        modEventBus.addListener(this::onCommonSetup);
        modEventBus.addListener(this::onRegisterCapabilities);

        modContainer.registerConfig(ModConfig.Type.COMMON, ModConfigs.SPEC);

        if (FMLEnvironment.dist.isClient()) {
            ClientBootstrap.init(modContainer);
        }

        LOGGER.info("Infinity Essence (NeoForge) mod initialized.");
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(ModFluids::registerFluidInteractions);
    }

    private void onRegisterCapabilities(final RegisterCapabilitiesEvent event) {
        // NeoForge only auto-registers FluidBucketWrapper for exact BucketItem.class (not subclasses).
        // Registering it on BlankEssenceBucketItem enables native interaction with Create's Creative Fluid Tank,
        // Fluid Tanks, Item Drains, Spouts, and all other modded fluid containers.
        event.registerItem(
                Capabilities.FluidHandler.ITEM,
                (stack, ctx) -> new FluidBucketWrapper(stack),
                ModItems.BLANK_ESSENCE_BUCKET.get()
        );
    }
}
