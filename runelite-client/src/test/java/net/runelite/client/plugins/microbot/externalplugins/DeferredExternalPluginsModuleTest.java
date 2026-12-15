package net.runelite.client.plugins.microbot.externalplugins;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.name.Names;
import com.google.inject.util.Modules;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Provider;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.launcher.DeferredExternalPluginsModule;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.MicrobotApi;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.ui.LocalPluginsPanel;
import okhttp3.OkHttpClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Verifies subclass substitution against real, unmodified manager lifecycle methods without a client or network. */
public class DeferredExternalPluginsModuleTest {
    private static final String DEFER_PROPERTY = "microbot.external-plugins.defer-startup";

    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private Injector injector;
    private PluginManager plugins;
    private ConfigManager config;
    private Path directory;
    private String previousProperty;

    @Before
    public void setUp() throws Exception {
        previousProperty = System.getProperty(DEFER_PROPERTY);
        System.setProperty(DEFER_PROPERTY, "true");
        directory = temporary.newFolder("isolated-plugins").toPath();
        plugins = mock(PluginManager.class);
        config = mock(ConfigManager.class);
        when(plugins.getPlugins()).thenReturn(Collections.emptyList());
        when(plugins.getActivePlugins()).thenReturn(Collections.emptyList());
        when(config.getConfiguration("microbotPluginManager", "pluginDirectory")).thenReturn(directory.toString());
        EventBus events = mock(EventBus.class);
        OkHttpClient http = mock(OkHttpClient.class);
        MicrobotPluginClient client = mock(MicrobotPluginClient.class);
        MicrobotApi api = mock(MicrobotApi.class);
        com.google.inject.Module dependencies = new AbstractModule() {
            @Override
            protected void configure() {
                // Providers deliberately avoid Guice member-injecting the mock objects' real class hierarchy.
                bind(PluginManager.class).toProvider(() -> plugins);
                bind(ConfigManager.class).toProvider(() -> config);
                bind(EventBus.class).toProvider(() -> events);
                bind(OkHttpClient.class).toProvider(() -> http);
                bind(MicrobotPluginClient.class).toProvider(() -> client);
                bind(MicrobotApi.class).toProvider(() -> api);
                bindConstant().annotatedWith(Names.named("safeMode")).to(false);
                bind(LivePluginManager.class);
                bind(MicrobotPluginManager.class);
            }
        };
        Constructor<DeferredLivePluginManager> isolatedConstructor = DeferredLivePluginManager.class.getDeclaredConstructor(
                PluginManager.class, ConfigManager.class, EventBus.class, boolean.class, Path.class, Provider.class);
        injector = Guice.createInjector(Modules.override(
                Modules.override(dependencies).with(new DeferredExternalPluginsModule())).with(new AbstractModule() {
            @Override
            protected void configure() {
                // Even shutdown-before-load must use this temporary directory, never the user's default cache.
                bind(Path.class).toInstance(directory);
                bind(DeferredLivePluginManager.class).toConstructor(isolatedConstructor).in(javax.inject.Singleton.class);
            }
        }));
    }

    @After
    public void tearDown() throws Exception {
        try {
            if (injector != null) {
                await(injector.getInstance(DeferredExternalPluginCoordinator.class).shutdown());
            }
            SwingUtilities.invokeAndWait(() -> { });
        } finally {
            if (previousProperty == null) {
                System.clearProperty(DEFER_PROPERTY);
            } else {
                System.setProperty(DEFER_PROPERTY, previousProperty);
            }
        }
    }

    @Test
    public void originalInjectionTypesResolveToTheSameSubclassSingletonsWithoutCycles() {
        DeferredExternalPluginCoordinator coordinator = injector.getInstance(DeferredExternalPluginCoordinator.class);
        LivePluginManager live = injector.getInstance(LivePluginManager.class);
        MicrobotPluginManager hub = injector.getInstance(MicrobotPluginManager.class);

        assertTrue(live instanceof DeferredLivePluginManager);
        assertTrue(hub instanceof DeferredMicrobotPluginManager);
        assertSame(live, injector.getInstance(DeferredLivePluginManager.class));
        assertSame(hub, injector.getInstance(DeferredMicrobotPluginManager.class));
        assertSame(live, injector.getInstance(LivePluginManager.class));
        assertSame(hub, injector.getInstance(MicrobotPluginManager.class));
        assertSame(coordinator, injector.getInstance(DeferredExternalPluginCoordinator.class));
    }

    @Test
    public void originalHubStartupAndOriginalLiveMutationsWaitForReadinessThenUseOriginalBookkeeping() throws Exception {
        MicrobotPluginManager hub = injector.getInstance(MicrobotPluginManager.class);
        LivePluginManager live = injector.getInstance(LivePluginManager.class);
        DeferredExternalPluginCoordinator coordinator = injector.getInstance(DeferredExternalPluginCoordinator.class);
        when(config.getConfiguration("microbotPluginVersions", "plugin.NotInstalled")).thenReturn("1.0:hash");

        SwingUtilities.invokeAndWait(hub::loadSideLoadPlugins);
        CompletableFuture<OperationResult> scan = live.rescan();
        CompletableFuture<OperationResult> install = live.install(directory.resolve("not-present.jar"));
        assertFalse(scan.isDone());
        assertFalse(install.isDone());
        assertFalse(coordinator.getStartupCompletion().isDone());
        assertFalse("No real loader work may run before readiness", Files.exists(directory.resolve(".runtime")));
        assertEquals(Optional.of("1.0"), hub.getInstalledPluginVersion("NotInstalled"));

        CompletableFuture<OperationResult> ready = coordinator.completeDeferredStartup(false);
        assertSame(ready, coordinator.completeDeferredStartup(true));
        assertTrue(await(ready).isSuccess());

        assertTrue(await(scan).isSuccess());
        assertFalse(await(install).isSuccess());
        assertTrue(Files.exists(directory.resolve(".runtime")));
        assertEquals(directory.toAbsolutePath().normalize(), live.getPluginDirectory());
        assertTrue(live.getInstalledPlugins().isEmpty());
        // The private original localPluginsLoaded flag is updated by super.loadSideLoadPlugins, without reflection.
        assertEquals(Optional.empty(), hub.getInstalledPluginVersion("NotInstalled"));
        verify(plugins, never()).preparePlugin(any(), anyCollection());
    }

    @Test
    public void originalLocalPanelCanStillInjectTheOriginalLiveType() throws Exception {
        assertNotNull(LocalPluginsPanel.class.getDeclaredConstructor(LivePluginManager.class, EventBus.class));
        final LocalPluginsPanel[] panel = new LocalPluginsPanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = injector.getInstance(LocalPluginsPanel.class));
        assertNotNull(panel[0]);
        assertFalse(Files.exists(directory.resolve(".runtime")));
    }

    @Test
    public void subclassPolicyBridgeReportsRealJarFailuresToBothCoordinatorAndOriginalHub() throws Exception {
        MicrobotPluginManager hub = injector.getInstance(MicrobotPluginManager.class);
        LivePluginManager live = injector.getInstance(LivePluginManager.class);
        DeferredExternalPluginCoordinator coordinator = injector.getInstance(DeferredExternalPluginCoordinator.class);
        Path broken = directory.resolve("Broken.jar");
        Files.write(broken, "not a ZIP".getBytes(StandardCharsets.UTF_8));
        hub.loadSideLoadPlugins();

        OperationResult result = await(coordinator.completeDeferredStartup(false));

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage(), result.getMessage().contains("Broken"));
        assertTrue(hub.getBlockedPlugins().containsKey("Broken"));
        Files.delete(broken);
        assertTrue(await(live.rescan()).isSuccess());
        assertFalse(hub.getBlockedPlugins().containsKey("Broken"));
    }

    @Test
    public void originalLiveShutdownBypassesTheGateAndPreventsLateStartup() throws Exception {
        MicrobotPluginManager hub = injector.getInstance(MicrobotPluginManager.class);
        LivePluginManager live = injector.getInstance(LivePluginManager.class);
        DeferredExternalPluginCoordinator coordinator = injector.getInstance(DeferredExternalPluginCoordinator.class);
        hub.loadSideLoadPlugins();
        CompletableFuture<OperationResult> queued = live.rescan();

        assertTrue(await(live.shutdown()).isSuccess());

        assertFalse(await(queued).isSuccess());
        assertFalse(await(coordinator.completeDeferredStartup(true)).isSuccess());
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
        verify(plugins, never()).preparePlugin(any(), anyCollection());
    }

    @Test
    public void cancelledOriginalBindingsCannotLoadOrStartScriptsLater() throws Exception {
        MicrobotPluginManager hub = injector.getInstance(MicrobotPluginManager.class);
        LivePluginManager live = injector.getInstance(LivePluginManager.class);
        DeferredExternalPluginCoordinator coordinator = injector.getInstance(DeferredExternalPluginCoordinator.class);
        hub.loadSideLoadPlugins();
        CompletableFuture<OperationResult> queued = live.install(directory.resolve("not-present.jar"));

        coordinator.cancelDeferredStartup("Client did not become ready.");

        assertFalse(await(queued).isSuccess());
        assertFalse(await(coordinator.completeDeferredStartup(true)).isSuccess());
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
        verify(plugins, never()).preparePlugin(any(), anyCollection());
    }

    private static OperationResult await(CompletableFuture<OperationResult> operation) throws Exception {
        return operation.get(10, TimeUnit.SECONDS);
    }
}
