package com.infinity.essence;

import com.infinity.essence.client.ClientBootstrap;
import com.infinity.essence.config.ModConfigs;
import com.infinity.essence.network.ModNetworking;
import com.infinity.essence.registry.ModBlockEntities;
import com.infinity.essence.registry.ModBlocks;
import com.infinity.essence.registry.ModCreativeTabs;
import com.infinity.essence.registry.ModFluids;
import com.infinity.essence.registry.ModItems;
import com.infinity.essence.registry.ModRecipeSerializers;
import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

@Mod(InfinityEssenceMod.MODID)
public class InfinityEssenceMod {

    public static final String MODID = "infinity_essence";
    public static final Logger LOGGER = LogUtils.getLogger();

    public InfinityEssenceMod() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        ModFluids.register(modEventBus);
        ModBlocks.register(modEventBus);
        ModBlockEntities.register(modEventBus);
        ModItems.register(modEventBus);
        ModRecipeSerializers.register(modEventBus);
        ModCreativeTabs.register(modEventBus);

        modEventBus.addListener(this::onCommonSetup);

        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ModConfigs.SPEC);

        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientBootstrap::init);

        LOGGER.info("Infinity Essence (1.20.1 Forge v2.5.2) mod initialized.");
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            ModNetworking.register();
            ModFluids.registerFluidInteractions();
        });
    }
}
