package dev.skytrack;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skytrack.data.ItemDatabase;
import dev.skytrack.data.PlayerData;
import dev.skytrack.data.Progression;
import dev.skytrack.ui.SkyTrackUi;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public class SkyTrackClient implements ClientModInitializer {
    public static final String MOD_ID = "skytrack";

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

    private static KeyMapping openKey;

    @Override
    public void onInitializeClient() {
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.skytrack.open",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_K,   // default: K, rebindable in Controls
                CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick()) {
                if (client.gui.screen() == null) {
                    SkyTrackUi.open();
                }
            }
        });

        SkyTrackSettings.load();
        Progression.loadBundled();
        PlayerData.loadCached();
        ItemDatabase.loadAsync();
        dev.skytrack.data.Upgrades.loadAsync();
    }
}
