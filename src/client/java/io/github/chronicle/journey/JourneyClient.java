package io.github.chronicle.journey;

import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;

public final class JourneyClient implements ClientModInitializer {
    private UUID token;

    @Override public void onInitializeClient() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> token = null);
        ClientPlayNetworking.registerGlobalReceiver(JourneyUi.View.ID,
                (view, context) -> context.client().execute(() -> receive(context.client(), view)));
        ClientPlayNetworking.registerGlobalReceiver(JourneyUi.RouteCheckView.ID, (view, context) -> context.client().execute(() -> {
            if (view.token().equals(token) && context.client().currentScreen instanceof JourneyEditorScreen screen) screen.updateRouteCheck(view);
        }));
    }

    private void receive(MinecraftClient client, JourneyUi.View view) {
        if (view.editor()) {
            var state = view.editorState();
            if (view.open()) {
                token = state.token();
                client.setScreen(new JourneyEditorScreen(client.currentScreen, state));
            } else if (state.token().equals(token) && client.currentScreen instanceof JourneyEditorScreen screen) {
                screen.update(state);
            }
        } else {
            var state = view.chart();
            if (view.open()) {
                token = state.token();
                client.setScreen(new JourneyChartScreen(state));
            } else if (state.token().equals(token) && client.currentScreen instanceof JourneyChartScreen screen) {
                screen.update(state);
            }
        }
    }

    static void send(JourneyUi.Action action, UUID token, String value) {
        if (ClientPlayNetworking.canSend(JourneyUi.Request.ID)) {
            ClientPlayNetworking.send(new JourneyUi.Request(action, token, value));
        }
    }
}
