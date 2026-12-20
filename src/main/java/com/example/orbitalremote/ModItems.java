package com.example.orbitalremote;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;

public class ModItems {
    public static final RegistryKey<Item> REMOTE_KEY =
            RegistryKey.of(RegistryKeys.ITEM, Identifier.of(OrbitalRemoteMod.MOD_ID, "orbital_remote"));

    public static Item REMOTE;

    public static void register() {
        REMOTE = Registry.register(Registries.ITEM, REMOTE_KEY,
                new RemoteItem(new Item.Settings().registryKey(REMOTE_KEY).maxCount(1)));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.TOOLS).register(entries -> entries.add(REMOTE));
    }
}
