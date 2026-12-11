package net.runelite.client.plugins.microbot.externalplugins;

import com.google.common.hash.Hashing;
import java.lang.reflect.Field;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.MicrobotApi;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Keeps Hub download failures separate from the live lifecycle and persisted installation state. */
public class MicrobotPluginManagerTest {
    private static final byte[] ARTIFACT = "downloaded plugin bytes".getBytes(StandardCharsets.UTF_8);
    private static final String HASH = Hashing.sha256().hashBytes(ARTIFACT).toString();
    private MicrobotPluginClient client;
    private ConfigManager config;
    private MicrobotApi telemetry;
    private LivePluginManager lifecycle;
    private MicrobotPluginManifest manifest;
    private MicrobotPluginManager manager;
    private PluginManager pluginManager;
    private int responseCode = 200;

    @Before
    public void setUp() {
        client = mock(MicrobotPluginClient.class);
        config = mock(ConfigManager.class);
        telemetry = mock(MicrobotApi.class);
        lifecycle = mock(LivePluginManager.class);
        manifest = new MicrobotPluginManifest();
        manifest.setInternalName("FixturePlugin");
        manifest.setDisplayName("Fixture");
        manifest.setVersion("1.2.3");
        manifest.setSha256(HASH);
        when(client.getJarURL(manifest, "1.2.3"))
                .thenReturn(HttpUrl.parse("https://plugins.example.invalid/fixture.jar"));
        when(lifecycle.shutdown()).thenReturn(CompletableFuture.completedFuture(OperationResult.success("Stopped")));
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(responseCode)
                .message("Fixture response")
                .body(ResponseBody.create(MediaType.parse("application/java-archive"), ARTIFACT))
                .build()).build();
        pluginManager = mock(PluginManager.class);
        manager = new MicrobotPluginManager(http, client, mock(EventBus.class),
                pluginManager, config, telemetry, lifecycle);
    }

    @After
    public void tearDown() throws Exception {
        manager.onClientShutdown(new ClientShutdown());
        Field downloads = MicrobotPluginManager.class.getDeclaredField("downloads");
        downloads.setAccessible(true);
        ((ExecutorService) downloads.get(manager)).shutdownNow();
    }

    @Test
    public void failedDownloadDoesNotTouchInstalledPlugin() throws Exception {
        responseCode = 503;
        OperationResult result = manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        verify(lifecycle, never()).installHub(any(Path.class), anyString(), any());
        verifyNoInteractions(config, telemetry);
    }

    @Test
    public void checksumMismatchDoesNotEnterLifecycle() throws Exception {
        manifest.setSha256("0000000000000000000000000000000000000000000000000000000000000000");
        OperationResult result = manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("checksum"));
        verify(lifecycle, never()).installHub(any(Path.class), anyString(), any());
        verifyNoInteractions(config, telemetry);
    }

    @Test
    public void insecureDownloadIsRejectedBeforeLifecycle() throws Exception {
        when(client.getJarURL(manifest, "1.2.3"))
                .thenReturn(HttpUrl.parse("http://plugins.example.invalid/fixture.jar"));

        OperationResult result = manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("HTTPS"));
        verify(lifecycle, never()).installHub(any(Path.class), anyString(), any());
        verifyNoInteractions(config, telemetry);
    }

    @Test
    public void failedLifecycleDoesNotCommitMetadataOrTelemetry() throws Exception {
        when(lifecycle.installHub(any(Path.class), eq("FixturePlugin"), eq(HASH)))
                .thenReturn(CompletableFuture.completedFuture(OperationResult.failure("Previous plugin retained")));

        OperationResult result = manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        verifyNoInteractions(config, telemetry);
    }

    @Test
    public void metadataCommitsOnlyAfterLifecycleCompletes() throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CompletableFuture<OperationResult> installed = new CompletableFuture<>();
        AtomicReference<Path> download = new AtomicReference<>();
        when(lifecycle.installHub(any(Path.class), eq("FixturePlugin"), eq(HASH))).thenAnswer(call -> {
            download.set(call.getArgument(0));
            called.countDown();
            return installed;
        });

        CompletableFuture<OperationResult> result = manager.installPlugin(manifest, null);
        try {
            assertTrue(called.await(5, TimeUnit.SECONDS));
            assertTrue(Files.exists(download.get()));
            assertFalse(result.isDone());
            verifyNoInteractions(config, telemetry);
        } finally {
            installed.complete(OperationResult.success("Installed"));
        }

        assertTrue(result.get(5, TimeUnit.SECONDS).isSuccess());
        verify(config).setConfiguration("microbotPluginVersions", "plugin.FixturePlugin", "1.2.3:" + HASH);
        verify(telemetry).increasePluginInstall("FixturePlugin", "Fixture", "1.2.3");
        assertFalse(Files.exists(download.get()));
    }

    @Test
    public void telemetryFailureDoesNotUndoSuccessfulInstallation() throws Exception {
        when(lifecycle.installHub(any(Path.class), eq("FixturePlugin"), eq(HASH)))
                .thenReturn(CompletableFuture.completedFuture(OperationResult.success("Installed")));
        doThrow(new IllegalStateException("Telemetry unavailable")).when(telemetry)
                .increasePluginInstall(anyString(), anyString(), anyString());

        assertTrue(manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS).isSuccess());
        verify(config).setConfiguration("microbotPluginVersions", "plugin.FixturePlugin", "1.2.3:" + HASH);
    }

    @Test
    public void submissionDuringExecutorShutdownReturnsFailureFuture() throws Exception {
        // Force the executor-rejection side of the race before the shutdown flag is observed.
        Field field = MicrobotPluginManager.class.getDeclaredField("downloads");
        field.setAccessible(true);
        ((ExecutorService) field.get(manager)).shutdown();

        OperationResult result = manager.installPlugin(manifest, null).get(5, TimeUnit.SECONDS);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("shutting down"));
        verify(lifecycle, never()).installHub(any(Path.class), anyString(), any());
        verifyNoInteractions(config, telemetry);
    }

    @Test
    public void onlyHubInstallsCountAsHubInstalled() throws Exception {
        Constructor<LivePluginManager.PluginEntry> constructor = LivePluginManager.PluginEntry.class.getDeclaredConstructor(
                String.class, String.class, String.class, Path.class, boolean.class, String.class, List.class, String.class);
        constructor.setAccessible(true);
        LivePluginManager.PluginEntry sideloaded = constructor.newInstance("private.SecretPlugin", "Secret", "1.0",
                Paths.get("SecretPlugin.jar"), true, "Ready", Collections.singletonList("private.SecretPlugin"), null);
        LivePluginManager.PluginEntry hub = constructor.newInstance("hub.AutoMinerPlugin", "Auto Miner", "2.0",
                Paths.get("AutoMinerPlugin.jar"), true, "Ready", Collections.singletonList("hub.AutoMinerPlugin"), "AutoMinerPlugin");
        when(lifecycle.getInstalledPlugins()).thenReturn(java.util.Arrays.asList(sideloaded, hub));
        when(config.getConfiguration("microbotPluginVersions", "plugin.FixturePlugin")).thenReturn("1.2.3:" + HASH);

        assertFalse(manager.isHubInstalled("SecretPlugin"));
        assertTrue(manager.isHubInstalled("AutoMinerPlugin"));
        assertTrue(manager.isHubInstalled("FixturePlugin"));
        assertFalse("an installation record alone is not a loaded plugin", manager.isLoadedFromHub("AutoMinerPlugin"));
        assertFalse(manager.isLoadedFromHub("SecretPlugin"));
    }

    @Test
    public void localJarReplacingAHubPluginIsNotHubInstalledDespiteAStaleVersionRecord() throws Exception {
        Constructor<LivePluginManager.PluginEntry> constructor = LivePluginManager.PluginEntry.class.getDeclaredConstructor(
                String.class, String.class, String.class, Path.class, boolean.class, String.class, List.class, String.class);
        constructor.setAccessible(true);
        LivePluginManager.PluginEntry local = constructor.newInstance("local.FixturePlugin", "Fixture", "9.9",
                Paths.get("FixturePlugin.jar"), true, "Ready", Collections.singletonList("local.FixturePlugin"), null);
        when(lifecycle.getInstalledPlugins()).thenReturn(Collections.singletonList(local));
        when(config.getConfiguration("microbotPluginVersions", "plugin.FixturePlugin")).thenReturn("1.2.3:" + HASH);

        assertFalse(manager.isHubInstalled("FixturePlugin"));
        assertFalse(manager.isLoadedFromHub("FixturePlugin"));
    }

    @Test
    public void installedMetadataContainsVersionAndHashRatherThanFileTimes() {
        when(config.getConfiguration("microbotPluginVersions", "plugin.FixturePlugin"))
                .thenReturn("1.2.3:" + HASH);

        assertEquals("1.2.3", manager.getInstalledPluginVersion("FixturePlugin").get());
        assertFalse(manager.getInstalledPluginVersion("UnknownPlugin").isPresent());
    }

    @Test
    public void incompleteInstalledMetadataDoesNotClaimAnInstalledVersion() {
        for (String record : java.util.Arrays.asList("1.2.3", "1.2.3:", ":" + HASH, "")) {
            when(config.getConfiguration("microbotPluginVersions", "plugin.FixturePlugin")).thenReturn(record);
            assertFalse("invalid version record: " + record,
                    manager.getInstalledPluginVersion("FixturePlugin").isPresent());
        }
        assertFalse(manager.getInstalledPluginVersion(null).isPresent());
        assertFalse(manager.getInstalledPluginVersion("").isPresent());
    }

    @Test
    public void installedInstancesExcludeInternalAndHiddenPlugins() {
        Plugin external = new HubFixturePlugin();
        when(pluginManager.getPlugins()).thenReturn(java.util.Arrays.asList(
                external, new InternalFixturePlugin(), new HiddenFixturePlugin()));

        assertEquals(Collections.singletonList(external), manager.getInstalledPlugins());
        assertTrue(manager.isLoaded("HubFixturePlugin"));
        assertTrue(manager.isLoaded("hubfixtureplugin"));
        assertFalse(manager.isLoaded("InternalFixturePlugin"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void hubLoadedStateRequiresTheOwningLoaderAndACurrentPluginInstance() throws Exception {
        HubFixturePlugin external = new HubFixturePlugin();
        when(pluginManager.getPlugins()).thenReturn(Collections.singletonList(external));
        Field loaders = MicrobotPluginManager.class.getDeclaredField("loaders");
        loaders.setAccessible(true);
        java.util.Map<String, java.net.URLClassLoader> loaded =
                (java.util.Map<String, java.net.URLClassLoader>) loaders.get(manager);
        try (java.net.URLClassLoader wrongLoader = new java.net.URLClassLoader(new java.net.URL[0])) {
            loaded.put("HubFixturePlugin", wrongLoader);
            assertFalse(manager.isLoadedFromHub("HubFixturePlugin"));
            loaded.clear();
        }
        assertFalse(manager.isLoadedFromHub("HubFixturePlugin"));
        assertTrue(manager.isLoaded("HubFixturePlugin"));
    }

    @PluginDescriptor(name = "Hub fixture", isExternal = true)
    public static class HubFixturePlugin extends Plugin {
    }

    @PluginDescriptor(name = "Internal fixture")
    public static class InternalFixturePlugin extends Plugin {
    }

    @PluginDescriptor(name = "Hidden fixture", isExternal = true, hidden = true)
    public static class HiddenFixturePlugin extends Plugin {
    }

    @Test
    public void newerVersionComparesInVersionOrder() {
        assertTrue(MicrobotPluginManager.isNewerVersion("1.10.0", "1.9.0"));
        assertFalse(MicrobotPluginManager.isNewerVersion("1.9.0", "1.10.0"));
        assertFalse(MicrobotPluginManager.isNewerVersion("1.0.0", "1.0.0"));
        assertTrue("Versions that cannot be ordered still count as different", MicrobotPluginManager.isNewerVersion("beta", "alpha"));
    }

    @Test
    public void newerVersionIgnoresALeadingV() {
        assertTrue(MicrobotPluginManager.isNewerVersion("v2.0.0", "v1.9.0"));
        assertTrue(MicrobotPluginManager.isNewerVersion("v1.2", "1.1"));
        assertTrue(MicrobotPluginManager.isNewerVersion("1.10", "1.9"));
        assertFalse(MicrobotPluginManager.isNewerVersion("v1.9.0", "v2.0.0"));
        assertFalse(MicrobotPluginManager.isNewerVersion("v1.1", "1.1"));
    }

    @Test
    public void localReplacementAndRemovalDoNotReportStaleHubVersion() throws Exception {
        when(config.getConfiguration("microbotPluginVersions", "plugin.FixturePlugin"))
                .thenReturn("1.2.3:" + HASH);
        Constructor<LivePluginManager.PluginEntry> constructor = LivePluginManager.PluginEntry.class.getDeclaredConstructor(
                String.class, String.class, String.class, Path.class, boolean.class, String.class, List.class, String.class);
        constructor.setAccessible(true);
        LivePluginManager.PluginEntry local = constructor.newInstance("fixture.FixturePlugin", "Fixture", "2.0.0",
                Paths.get("FixturePlugin.jar"), false, "Ready", Collections.singletonList("fixture.FixturePlugin"), null);
        when(lifecycle.getInstalledPlugins()).thenReturn(Collections.singletonList(local));
        Field localPluginsLoaded = MicrobotPluginManager.class.getDeclaredField("localPluginsLoaded");
        localPluginsLoaded.setAccessible(true);
        localPluginsLoaded.setBoolean(manager, true);

        assertEquals("2.0.0", manager.getInstalledPluginVersion("FixturePlugin").get());

        when(lifecycle.getInstalledPlugins()).thenReturn(Collections.emptyList());
        assertFalse(manager.getInstalledPluginVersion("FixturePlugin").isPresent());
        verify(config, never()).getConfiguration("microbotPluginVersions", "plugin.FixturePlugin");
    }

    @Test
    public void hubPluginVersionFallsBackToLiveEntryWhenConfigIsMissing() throws Exception {
        Constructor<LivePluginManager.PluginEntry> constructor = LivePluginManager.PluginEntry.class.getDeclaredConstructor(
                String.class, String.class, String.class, Path.class, boolean.class, String.class, List.class, String.class);
        constructor.setAccessible(true);
        LivePluginManager.PluginEntry hub = constructor.newInstance("hub.AutoMinerPlugin", "Auto Miner", "2.0.1",
                Paths.get("AutoMinerPlugin.jar"), true, "Ready", Collections.singletonList("hub.AutoMinerPlugin"), "AutoMinerPlugin");
        when(lifecycle.getInstalledPlugins()).thenReturn(Collections.singletonList(hub));
        when(config.getConfiguration("microbotPluginVersions", "plugin.AutoMinerPlugin")).thenReturn(null);

        assertEquals("2.0.1", manager.getInstalledPluginVersion("AutoMinerPlugin").get());
    }
}
