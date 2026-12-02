package com.mcsync.client;

import com.mcsync.ui.MainScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ClientInitializer implements ClientModInitializer {
    public static final String MOD_ID = "mc-sync";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        LOGGER.info("YC_MCSync v0.3.0 initialized.");

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof TitleScreen) {
                ButtonWidget syncButton = ButtonWidget.builder(
                        Text.literal("YC_MCSync"),
                        btn -> client.setScreen(new MainScreen(screen))
                ).position(scaledWidth - 96, 8).size(88, 20).build();

                Screens.getButtons(screen).add(syncButton);
            }
        });
    }
}
