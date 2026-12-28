package dev.xetpy.autovillager;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Modules;

public class AutoVillagerAddon extends MeteorAddon {
    @Override
    public void onInitialize() {
        Modules.get().add(new AutoVillager());
    }

    @Override
    public String getPackage() {
        return "dev.xetpy.autovillager";
    }
}
