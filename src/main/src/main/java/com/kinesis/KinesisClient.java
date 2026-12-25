package com.kinesis;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.util.function.Consumer;

public class KinesisClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("kinesis", "main"));
        KeyMapping menu = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.kinesis.menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_V, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menu.consumeClick()) if (client.gui.screen() == null) client.gui.setScreen(elements());
        });
    }

    private static Screen elements() {
        String[] names = new String[Powers.ELEMENTS.length + 1];
        for (int i = 0; i < Powers.ELEMENTS.length; i++) names[i] = Powers.ELEMENTS[i][0];
        names[names.length - 1] = "omni";
        return new Grid("Choose an element", names, e -> Minecraft.getInstance().gui.setScreen(
            new Grid(e + ": choose a move", Powers.MOVES, m -> {
                Minecraft.getInstance().player.connection.sendCommand("kinesis " + e + " " + m);
                Minecraft.getInstance().gui.setScreen(null);
            })));
    }

    private static class Grid extends Screen {
        private final String[] options;
        private final Consumer<String> pick;

        Grid(String title, String[] options, Consumer<String> pick) {
            super(Component.literal(title));
            this.options = options;
            this.pick = pick;
        }

        @Override
        protected void init() {
            for (int i = 0; i < options.length; i++) {
                String option = options[i];
                addRenderableWidget(Button.builder(Component.literal(option), b -> pick.accept(option))
                    .bounds(width / 2 - 156 + (i % 5) * 63, 20 + (i / 5) * 22, 60, 20).build());
            }
        }
    }
}
