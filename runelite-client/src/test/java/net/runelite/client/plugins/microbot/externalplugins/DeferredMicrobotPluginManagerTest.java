package net.runelite.client.plugins.microbot.externalplugins;

import com.google.gson.JsonArray;
import java.util.Collections;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.launcher.StartupPolicyLaunchControl;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.MicrobotApi;
import okhttp3.OkHttpClient;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DeferredMicrobotPluginManagerTest {
    private final MicrobotPluginClient client = mock(MicrobotPluginClient.class);
    private final LivePluginManager live = mock(LivePluginManager.class);
    private final DeferredExternalPluginCoordinator coordinator = mock(DeferredExternalPluginCoordinator.class);
    private DeferredMicrobotPluginManager manager;

    @Before
    public void setUp() throws Exception {
        when(client.downloadManifest()).thenReturn(Collections.emptyList());
        when(client.fetchAllReleases()).thenReturn(new JsonArray());
        manager = new DeferredMicrobotPluginManager(mock(OkHttpClient.class), client,
                mock(EventBus.class), mock(PluginManager.class), mock(ConfigManager.class),
                mock(MicrobotApi.class), live, coordinator);
    }

    @Test
    public void skipsOnlyOnlineInitializationWhileStartupPolicyIsActive() throws Exception {
        assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
        manager.init();
        verify(client).downloadManifest();
        verify(client).fetchAllReleases();

        try (StartupPolicyLaunchControl ignored = StartupPolicyLaunchControl.prepare(new String[0])) {
            assertTrue(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
            manager.init();
            verify(client, times(1)).downloadManifest();
            verify(client, times(1)).fetchAllReleases();
        }

        assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
        manager.init();
        verify(client, times(2)).downloadManifest();
        verify(client, times(2)).fetchAllReleases();
    }

    @Test
    public void localJarLoadingStillUsesTheDeferredOriginalLifecycle() throws Exception {
        try (StartupPolicyLaunchControl ignored = StartupPolicyLaunchControl.prepare(new String[0])) {
            manager.init();
            manager.loadSideLoadPlugins();

            ArgumentCaptor<Runnable> load = ArgumentCaptor.forClass(Runnable.class);
            verify(coordinator).loadAtStartup(load.capture());
            verify(live, never()).loadAtStartup();
            verifyNoInteractions(client);

            load.getValue().run();

            verify(live).loadAtStartup();
            verifyNoInteractions(client);
        }
    }
}
