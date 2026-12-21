package com.infinity.essence.compat.create;

import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Optional Mixin config plugin: only applies Create compatibility mixins when the Create mod ("create")
 * is actually present, keeping Create strictly an optional soft dependency.
 */
public class CreateCompatMixinPlugin implements IMixinConfigPlugin {

    private boolean createLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        var loadingModList = FMLLoader.getLoadingModList();
        this.createLoaded = loadingModList != null && loadingModList.getModFileById("create") != null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return createLoaded;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
