package net.runelite.client.plugins.microbot.externalplugins;

import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.launcher.StartupPolicyLaunchControl;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.MicrobotApi;
import okhttp3.OkHttpClient;

/** Delays the entire original startup method, including its private metadata bookkeeping. */
@Singleton
public final class DeferredMicrobotPluginManager extends MicrobotPluginManager {
    private final DeferredExternalPluginCoordinator coordinator;

    @Inject
    public DeferredMicrobotPluginManager(OkHttpClient http, MicrobotPluginClient client, EventBus events,
            PluginManager plugins, ConfigManager config, MicrobotApi api, LivePluginManager live,
            DeferredExternalPluginCoordinator coordinator) {
        super(http, client, events, plugins, config, api, live);
        this.coordinator = coordinator;
    }

    @Override
    public void init() {
        if (!StartupPolicyLaunchControl.shouldSkipOnlineInitialization()) {
            super.init();
        }
    }

    @Override
    public void loadSideLoadPlugins() {
        coordinator.loadAtStartup(super::loadSideLoadPlugins);
    }
}
