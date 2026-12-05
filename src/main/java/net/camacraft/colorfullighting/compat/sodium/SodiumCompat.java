package net.camacraft.colorfullighting.compat.sodium;

import net.neoforged.fml.ModList;

public class SodiumCompat {
    public static boolean isSodiumLoaded() {
        return ModList.get().isLoaded("rubidium") || ModList.get().isLoaded("embeddium") || ModList.get().isLoaded("sodium");
    }
}
