package com.example.orbitalremote;

import net.fabricmc.api.ModInitializer;

public class OrbitalRemoteMod implements ModInitializer {
    public static final String MOD_ID = "orbitalremote";

    @Override
    public void onInitialize() {
        ModItems.register();
        OrbitalStrike.init();
    }
}
