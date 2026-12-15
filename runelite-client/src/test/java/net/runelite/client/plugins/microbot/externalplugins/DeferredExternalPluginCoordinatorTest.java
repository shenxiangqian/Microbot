package net.runelite.client.plugins.microbot.externalplugins;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.LoadPolicy;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.PluginEntry;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.InOrder;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Tests the barrier independently of artifact/reload behavior covered by LivePluginManagerTest. */
public class DeferredExternalPluginCoordinatorTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    private final AtomicReference<LoadPolicy> bridge = new AtomicReference<>();
    private final List<Plugin> registered = new ArrayList<>();
    private final Set<Plugin> enabled = ConcurrentHashMap.newKeySet();
    private final Set<Plugin> active = ConcurrentHashMap.newKeySet();
    private LivePluginManager live;
    private PluginManager plugins;
    private ConfigManager config;
    private DeferredExternalPluginCoordinator coordinator;

    @Before
    public void setUp() throws Exception {
        live = mock(LivePluginManager.class);
        plugins = mock(PluginManager.class);
        config = mock(ConfigManager.class);
        doAnswer(call -> {
            bridge.set(call.getArgument(0));
            return null;
        }).when(live).setLoadPolicy(any(LoadPolicy.class));
        when(live.getInstalledPlugins()).thenReturn(Collections.emptyList());
        when(live.shutdown()).thenReturn(successful("Stopped."));
        when(live.rescan()).thenReturn(successful("Refreshed."));
        when(live.install(any(Path.class))).thenReturn(successful("Installed."));
        when(live.install(any(Path.class), anyString())).thenReturn(successful("Installed."));
        when(live.installHub(any(Path.class), anyString(), anyString())).thenReturn(successful("Installed hub."));
        when(live.reload(anyString())).thenReturn(successful("Reloaded."));
        when(live.remove(anyString())).thenReturn(successful("Removed."));
        when(live.removeHub(anyString())).thenReturn(successful("Removed hub."));
        when(live.changePluginDirectory(any(Path.class))).thenReturn(successful("Changed folder."));
        when(plugins.getPlugins()).thenReturn(registered);
        when(plugins.isPluginEnabled(any(Plugin.class))).thenAnswer(call -> enabled.contains(call.getArgument(0)));
        when(plugins.isPluginActive(any(Plugin.class))).thenAnswer(call -> active.contains(call.getArgument(0)));
        when(plugins.startPlugin(any(Plugin.class), eq(false))).thenAnswer(call -> {
            assertTrue("Plugin lifecycle stays on EDT", SwingUtilities.isEventDispatchThread());
            active.add(call.getArgument(0));
            return true;
        });
        coordinator = new DeferredExternalPluginCoordinator(live, plugins, config, false, true);
    }

    @After
    public void tearDown() throws Exception {
        await(coordinator.shutdown());
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    public void earlyStartupCallReturnsOnEdtWithoutInvokingTheLoader() throws Exception {
        SwingUtilities.invokeAndWait(coordinator::loadAtStartup);

        assertFalse(coordinator.getStartupCompletion().isDone());
        verify(live, never()).loadAtStartup();
        verify(live, never()).rescan();
    }

    @Test
    public void earlyMutationsWaitAndReadinessLoadsOnlyOnceOnItsOwnBackgroundThread() throws Exception {
        Path source = Paths.get("script.jar");
        List<CompletableFuture<OperationResult>> queued = Arrays.asList(
                coordinator.rescan(), coordinator.install(source), coordinator.install(source, "script"),
                coordinator.installHub(source, "hub", "hash"), coordinator.reload("script"),
                coordinator.remove("script"), coordinator.removeHub("hub"),
                coordinator.changePluginDirectory(Paths.get("plugins")));
        for (CompletableFuture<OperationResult> operation : queued) {
            assertFalse(operation.isDone());
        }
        verify(live, never()).install(any(Path.class));
        verify(live, never()).rescan();
        doAnswer(call -> {
            assertFalse(SwingUtilities.isEventDispatchThread());
            assertEquals("microbot-deferred-plugins", Thread.currentThread().getName());
            return null;
        }).when(live).loadAtStartup();

        CompletableFuture<OperationResult> completion = coordinator.completeDeferredStartup(false);
        assertSame(completion, coordinator.completeDeferredStartup(true));
        assertTrue(await(completion).isSuccess());
        for (CompletableFuture<OperationResult> operation : queued) {
            assertTrue(await(operation).isSuccess());
        }

        verify(live, times(1)).loadAtStartup();
        verify(live).install(source);
        verify(live).install(source, "script");
        verify(live).installHub(source, "hub", "hash");
        verify(live).rescan();
        verify(live).reload("script");
        verify(live).remove("script");
        verify(live).removeHub("hub");
        verify(live).changePluginDirectory(Paths.get("plugins"));
    }

    @Test
    public void savedStartupRestoresOnlyTheOneEnabledRunnableScriptFromTheLoadedJar() throws Exception {
        Plugin first = new FirstExternal();
        Plugin second = new SecondExternal();
        Plugin unrelated = new UnrelatedExternal();
        installSnapshot(first, second);
        registered.add(unrelated);
        enabled.add(first);
        enabled.add(unrelated);

        assertTrue(await(coordinator.completeDeferredStartup(true)).isSuccess());

        verify(plugins).startPlugin(first, false);
        verify(plugins, never()).startPlugin(second, false);
        verify(plugins, never()).startPlugin(unrelated, false);
        verifyNoInteractions(config);
    }

    @Test
    public void multipleSavedEnabledScriptsRemainStoppedWithoutChangingSavedConfiguration() throws Exception {
        Plugin first = new FirstExternal();
        Plugin second = new SecondExternal();
        installSnapshot(first, second);
        enabled.add(first);
        enabled.add(second);

        OperationResult result = await(coordinator.completeDeferredStartup(true));

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("Multiple external scripts"));
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
        verifyNoInteractions(config);
        assertTrue(await(coordinator.rescan()).isSuccess());
    }

    @Test
    public void explicitScriptModeDoesNotRestoreAnySavedEnabledScript() throws Exception {
        Plugin first = new FirstExternal();
        installSnapshot(first);
        enabled.add(first);

        assertTrue(await(coordinator.completeDeferredStartup(false)).isSuccess());

        verify(plugins, never()).isPluginEnabled(any(Plugin.class));
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
    }

    @Test
    public void shutdownBeforeReadinessReleasesWaitersAndNeverCallsTheInitialLoader() throws Exception {
        CompletableFuture<OperationResult> rescan = coordinator.rescan();
        CompletableFuture<OperationResult> install = coordinator.install(Paths.get("script.jar"));
        doAnswer(call -> {
            assertTrue("Waiters must release before delegating cleanup", rescan.isDone());
            assertTrue(install.isDone());
            assertFalse(coordinator.getStartupCompletion().join().isSuccess());
            return successful("Stopped.");
        }).when(live).shutdown();

        CompletableFuture<OperationResult> shutdown = coordinator.shutdown();

        assertSame(shutdown, coordinator.shutdown());
        assertTrue(await(shutdown).isSuccess());
        assertFalse(await(rescan).isSuccess());
        assertFalse(await(install).isSuccess());
        assertFalse(await(coordinator.completeDeferredStartup(true)).isSuccess());
        verify(live, times(1)).shutdown();
        verify(live, never()).loadAtStartup();
        verify(live, never()).rescan();
        verify(live, never()).install(any(Path.class));
    }

    @Test
    public void cancellationClosesTheGateBeforeReleasingQueuedOperations() throws Exception {
        Path source = Paths.get("script.jar");
        List<CompletableFuture<OperationResult>> pending = Arrays.asList(
                coordinator.rescan(), coordinator.install(source), coordinator.install(source, "script"),
                coordinator.installHub(source, "hub", "hash"), coordinator.reload("script"),
                coordinator.remove("script"), coordinator.removeHub("hub"),
                coordinator.changePluginDirectory(Paths.get("plugins")));

        coordinator.cancelDeferredStartup("Client did not become ready.");

        assertEquals("Client did not become ready.", await(coordinator.getStartupCompletion()).getMessage());
        for (CompletableFuture<OperationResult> mutation : pending) {
            assertFalse(await(mutation).isSuccess());
        }
        assertFalse(await(coordinator.rescan()).isSuccess());
        assertFalse(await(coordinator.completeDeferredStartup(true)).isSuccess());
        verify(live, never()).loadAtStartup();
        verify(live, never()).rescan();
        verify(live, times(1)).shutdown();
        verify(live).setLoadPolicy(any(LoadPolicy.class));
        verifyNoMoreInteractions(live);
    }

    @Test
    public void cancellationDuringTheExistingLoadNeverRestoresAScriptAfterItReturns() throws Exception {
        Plugin first = new FirstExternal();
        installSnapshot(first);
        enabled.add(first);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return null;
        }).when(live).loadAtStartup();
        try {
            CompletableFuture<OperationResult> completion = coordinator.completeDeferredStartup(true);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            coordinator.cancelDeferredStartup("Cancelled while loading.");
            assertFalse(await(completion).isSuccess());
        } finally {
            release.countDown();
        }
        SwingUtilities.invokeAndWait(() -> { });
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
        verify(live, times(1)).shutdown();
    }

    @Test
    public void initialPolicyFailuresReachTheCallerAndOriginalPolicyWithoutDisablingRetry() throws Exception {
        LoadPolicy original = mock(LoadPolicy.class);
        coordinator.setLoadPolicy(original);
        doAnswer(call -> {
            bridge.get().blocked("Broken", "1", "load", "Invalid JAR");
            bridge.get().loaded("Healthy");
            return null;
        }).when(live).loadAtStartup();

        OperationResult result = await(coordinator.completeDeferredStartup(false));

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("Broken: Invalid JAR"));
        verify(original).blocked("Broken", "1", "load", "Invalid JAR");
        verify(original).loaded("Healthy");
        assertTrue(await(coordinator.rescan()).isSuccess());
        verify(live).rescan();
        PluginDescriptor descriptor = FirstExternal.class.getAnnotation(PluginDescriptor.class);
        when(original.blockReason("FirstExternal", descriptor)).thenReturn("Incompatible");
        assertEquals("Incompatible", bridge.get().blockReason("FirstExternal", descriptor));
    }

    @Test
    public void compatibilityNoticesAreForwardedWithoutFailingTheInitialScan() throws Exception {
        LoadPolicy original = mock(LoadPolicy.class);
        coordinator.setLoadPolicy(original);
        doAnswer(call -> {
            bridge.get().blocked("Incompatible", "1", "compatibility check", "Requires newer client");
            return null;
        }).when(live).loadAtStartup();

        assertTrue(await(coordinator.completeDeferredStartup(false)).isSuccess());

        verify(original).blocked("Incompatible", "1", "compatibility check", "Requires newer client");
    }

    @Test
    public void thrownInitialLoadFailureCompletesNormallyAndStillAllowsManualRetry() throws Exception {
        doThrow(new IllegalStateException("Fixture load failed")).when(live).loadAtStartup();

        OperationResult result = await(coordinator.completeDeferredStartup(false));

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("IllegalStateException"));
        assertTrue(await(coordinator.rescan()).isSuccess());
    }

    @Test
    public void realUnmodifiedLoaderDefersBadJarDiscoveryReportsItsFailureAndCanRetry() throws Exception {
        await(coordinator.shutdown());
        Path folder = temporary.newFolder("real-plugins").toPath();
        Path broken = folder.resolve("Broken.jar");
        Files.write(broken, "Not a ZIP".getBytes(StandardCharsets.UTF_8));
        LivePluginManager actualLoader = new LivePluginManager(plugins, config, mock(EventBus.class), false, folder);
        coordinator = new DeferredExternalPluginCoordinator(actualLoader, plugins, config, false, true);

        coordinator.loadAtStartup();
        assertFalse(coordinator.getStartupCompletion().isDone());
        assertFalse(Files.exists(folder.resolve(".runtime")));
        OperationResult result = await(coordinator.completeDeferredStartup(false));

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage(), result.getMessage().contains("Broken"));
        Files.delete(broken);
        assertTrue(await(coordinator.rescan()).isSuccess());
        verify(plugins, never()).preparePlugin(any(), anyCollection());
    }

    @Test
    public void queuedWatchChoiceIsAppliedOnlyAfterTheExistingInitialScan() throws Exception {
        coordinator.setWatching(true);
        coordinator.setWatching(false);
        coordinator.setWatching(true);
        verify(live, never()).setWatching(anyBoolean());

        assertTrue(await(coordinator.completeDeferredStartup(false)).isSuccess());

        InOrder order = inOrder(live);
        order.verify(live).loadAtStartup();
        order.verify(live).setWatching(true);
        verify(live, times(1)).setWatching(true);
        verify(config, times(2)).setConfiguration("microbotPluginManager", "watchFolder", true);
        verify(config).setConfiguration("microbotPluginManager", "watchFolder", false);
    }

    @Test
    public void configuredFolderIsVisibleToTheUiBeforeTheRealLoaderRuns() {
        Path configured = Paths.get("configured-plugins").toAbsolutePath().normalize();
        when(config.getConfiguration("microbotPluginManager", "pluginDirectory")).thenReturn(configured.toString());

        assertEquals(configured, coordinator.getPluginDirectory());

        verify(live, never()).getPluginDirectory();
        verify(live, never()).loadAtStartup();
    }

    @Test
    public void safeModeRejectsTheInitialLoadAndNeverEnablesAQueuedWatcher() throws Exception {
        await(coordinator.shutdown());
        clearInvocations(live);
        coordinator = new DeferredExternalPluginCoordinator(live, plugins, config, true, true);
        when(live.rescan()).thenReturn(CompletableFuture.completedFuture(OperationResult.failure("Safe mode.")));
        coordinator.setWatching(true);
        CompletableFuture<OperationResult> rescan = coordinator.rescan();

        assertFalse(await(coordinator.completeDeferredStartup(true)).isSuccess());
        assertFalse(await(rescan).isSuccess());

        verify(live, never()).loadAtStartup();
        verify(live, never()).setWatching(true);
        verify(plugins, never()).startPlugin(any(Plugin.class), anyBoolean());
    }

    @Test
    public void ordinaryEntryRetainsSynchronousLoadingAndImmediateOperations() throws Exception {
        await(coordinator.shutdown());
        clearInvocations(live);
        coordinator = new DeferredExternalPluginCoordinator(live, plugins, config, false, false);
        AtomicReference<Thread> caller = new AtomicReference<>();
        doAnswer(call -> {
            caller.set(Thread.currentThread());
            return null;
        }).when(live).loadAtStartup();

        coordinator.loadAtStartup();

        assertSame(Thread.currentThread(), caller.get());
        assertTrue(coordinator.getStartupCompletion().isDone());
        assertTrue(await(coordinator.rescan()).isSuccess());
        coordinator.completeDeferredStartup(true);
        verify(live, times(1)).loadAtStartup();
    }

    private void installSnapshot(Plugin... instances) {
        registered.addAll(Arrays.asList(instances));
        PluginEntry entry = mock(PluginEntry.class);
        List<String> names = new ArrayList<>();
        for (Plugin instance : instances) {
            names.add(instance.getClass().getName());
        }
        when(entry.getClassNames()).thenReturn(names);
        when(live.getInstalledPlugins()).thenReturn(Collections.singletonList(entry));
    }

    private static CompletableFuture<OperationResult> successful(String text) {
        return CompletableFuture.completedFuture(OperationResult.success(text));
    }

    private static OperationResult await(CompletableFuture<OperationResult> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    @PluginDescriptor(name = "First external", isExternal = true, enabledByDefault = false)
    public static class FirstExternal extends Plugin { }

    @PluginDescriptor(name = "Second external", isExternal = true, enabledByDefault = false)
    public static class SecondExternal extends Plugin { }

    @PluginDescriptor(name = "Unrelated external", isExternal = true, enabledByDefault = false)
    public static class UnrelatedExternal extends Plugin { }
}
