package net.runelite.client.plugins.microbot.externalplugins;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ExternalPluginsChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.LoadPolicy;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.PluginEntry;

/** Defers the existing loader as a whole; artifact, configuration and reload logic stay in LivePluginManager. */
@Singleton
@Slf4j
public final class DeferredExternalPluginCoordinator {
    private final Supplier<LivePluginManager> liveProvider;
    private volatile Runnable originalLoad;
    private volatile Supplier<CompletableFuture<OperationResult>> originalShutdown;
    private volatile Consumer<Boolean> originalWatching;
    @Inject
    private EventBus eventBus;
    private final PluginManager plugins;
    private final ConfigManager config;
    private final boolean safeMode;
    private final boolean deferred;
    private final CompletableFuture<OperationResult> startupCompletion = new CompletableFuture<>();
    private final ConcurrentLinkedQueue<String> startupFailures = new ConcurrentLinkedQueue<>();
    private final ExecutorService startupWorker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "microbot-deferred-plugins");
        thread.setDaemon(true);
        thread.setContextClassLoader(DeferredExternalPluginCoordinator.class.getClassLoader());
        return thread;
    });
    private volatile LoadPolicy loadPolicy;
    private volatile boolean collectingStartupFailures;
    private volatile boolean closed;
    private boolean startupRequested;
    private boolean startupScheduled;
    private Boolean pendingWatching;
    private CompletableFuture<OperationResult> shutdownCompletion;

    @Inject
    DeferredExternalPluginCoordinator(Provider<LivePluginManager> live, PluginManager plugins, ConfigManager config,
            @Named("safeMode") boolean safeMode) {
        this(live::get, plugins, config, safeMode,
                Boolean.getBoolean("microbot.external-plugins.defer-startup"), false);
    }

    DeferredExternalPluginCoordinator(LivePluginManager live, PluginManager plugins, ConfigManager config,
            boolean safeMode, boolean deferred) {
        this(() -> live, plugins, config, safeMode, deferred, true);
    }

    private DeferredExternalPluginCoordinator(Supplier<LivePluginManager> live, PluginManager plugins,
            ConfigManager config, boolean safeMode, boolean deferred, boolean observeRawLoader) {
        this.liveProvider = live;
        this.plugins = plugins;
        this.config = config;
        this.safeMode = safeMode;
        this.deferred = deferred;
        if (observeRawLoader) {
            LivePluginManager manager = live.get();
            bindOriginalLifecycle(manager::loadAtStartup, manager::shutdown, manager::setWatching);
            manager.setLoadPolicy(new LoadPolicy() {
                @Override
                public String blockReason(String internalName, PluginDescriptor descriptor) {
                    LoadPolicy policy = loadPolicy;
                    return policy == null ? null : policy.blockReason(internalName, descriptor);
                }

                @Override
                public void blocked(String internalName, String version, String phase, String reason) {
                    onPluginLoadFailure(internalName, phase, reason);
                    LoadPolicy policy = loadPolicy;
                    if (policy != null) {
                        policy.blocked(internalName, version, phase, reason);
                    }
                }

                @Override
                public void loaded(String internalName) {
                    LoadPolicy policy = loadPolicy;
                    if (policy != null) {
                        policy.loaded(internalName);
                    }
                }
            });
        }
        if (!deferred) {
            startupCompletion.complete(OperationResult.success("External plugin startup is not deferred."));
        }
    }

    private LivePluginManager live() {
        return liveProvider.get();
    }

    synchronized void bindOriginalLifecycle(Runnable load,
            Supplier<CompletableFuture<OperationResult>> shutdown, Consumer<Boolean> watching) {
        if (!startupRequested) {
            originalLoad = Objects.requireNonNull(load);
        }
        originalShutdown = Objects.requireNonNull(shutdown);
        originalWatching = Objects.requireNonNull(watching);
    }

    private void ensureOriginalLifecycle() {
        if (originalLoad == null || originalShutdown == null || originalWatching == null) {
            LivePluginManager manager = live();
            synchronized (this) {
                if (originalLoad == null || originalShutdown == null || originalWatching == null) {
                    bindOriginalLifecycle(manager::loadAtStartup, manager::shutdown, manager::setWatching);
                }
            }
        }
    }

    private Runnable loadAction() {
        ensureOriginalLifecycle();
        return originalLoad;
    }

    private Supplier<CompletableFuture<OperationResult>> shutdownAction() {
        ensureOriginalLifecycle();
        return originalShutdown;
    }

    private Consumer<Boolean> watchingAction() {
        ensureOriginalLifecycle();
        return originalWatching;
    }

    void onPluginLoadFailure(String internalName, String phase, String reason) {
        if (collectingStartupFailures && "load".equals(phase)) {
            startupFailures.add(internalName + ": " + reason);
        }
        log.warn("External script {} could not be loaded during {}", internalName, phase);
    }

    void setLoadPolicy(LoadPolicy policy) {
        loadPolicy = policy;
    }

    public void loadAtStartup() {
        loadAtStartup(loadAction());
    }

    void loadAtStartup(Runnable load) {
        synchronized (this) {
            if (closed || (deferred && startupScheduled)) {
                return;
            }
            originalLoad = Objects.requireNonNull(load);
            if (deferred) {
                if (!startupRequested) {
                    startupRequested = true;
                    log.info("External JAR loading deferred until the client is ready");
                }
                return;
            }
        }
        load.run();
    }

    public CompletableFuture<OperationResult> getStartupCompletion() {
        return startupCompletion;
    }

    public synchronized CompletableFuture<OperationResult> completeDeferredStartup(boolean restoreEnabledPlugins) {
        if (deferred && !closed && !startupScheduled) {
            startupScheduled = true;
            startupWorker.execute(() -> loadDeferredPlugins(restoreEnabledPlugins));
        }
        return startupCompletion;
    }

    private void loadDeferredPlugins(boolean restoreEnabledPlugins) {
        if (closed) {
            return;
        }
        OperationResult loaded;
        collectingStartupFailures = true;
        try {
            if (safeMode) {
                finishStartup(OperationResult.failure("External plugins are unavailable in safe mode."));
                return;
            }
            log.info("Loading external JARs after client startup");
            loadAction().run();
            loaded = startupFailures.isEmpty() ? OperationResult.success("External JAR loading completed.")
                    : OperationResult.failure(String.join("\n", startupFailures));
            applyPendingWatching();
        } catch (Exception | LinkageError | AssertionError failure) {
            log.warn("Deferred external plugin loading failed ({})", failure.getClass().getSimpleName());
            finishStartup(OperationResult.failure("External JAR loading failed (" + failure.getClass().getSimpleName() + ")."));
            return;
        } finally {
            collectingStartupFailures = false;
        }
        if (!restoreEnabledPlugins || closed) {
            finishStartup(loaded);
            return;
        }
        final OperationResult scanResult = loaded;
        SwingUtilities.invokeLater(() -> {
            OperationResult restored;
            try {
                restored = restoreEnabledScript();
            } catch (Exception | LinkageError | AssertionError failure) {
                log.warn("Saved external script startup failed ({})", failure.getClass().getSimpleName());
                restored = OperationResult.failure("Saved external script startup failed (" + failure.getClass().getSimpleName() + ").");
            }
            finishStartup(scanResult.isSuccess() ? restored : scanResult);
        });
    }

    private OperationResult restoreEnabledScript() throws Exception {
        if (closed) {
            return OperationResult.failure("External plugin startup was cancelled.");
        }
        Set<String> loadedTypes = new HashSet<>();
        live().getInstalledPlugins().forEach(entry -> loadedTypes.addAll(entry.getClassNames()));
        List<Plugin> enabled = new ArrayList<>();
        for (Plugin plugin : plugins.getPlugins()) {
            PluginDescriptor descriptor = plugin.getClass().getAnnotation(PluginDescriptor.class);
            if (loadedTypes.contains(plugin.getClass().getName()) && descriptor != null && descriptor.isExternal()
                    && !descriptor.hidden() && !descriptor.disable() && !descriptor.disableOnStartUp()
                    && plugins.isPluginEnabled(plugin)) {
                enabled.add(plugin);
            }
        }
        if (enabled.size() > 1) {
            log.error("{} external scripts are saved as enabled; none was started", enabled.size());
            return OperationResult.failure("Multiple external scripts are saved as enabled; none was started.");
        }
        if (enabled.size() == 1 && !closed) {
            Plugin plugin = enabled.get(0);
            if (!plugins.startPlugin(plugin, false) && !plugins.isPluginActive(plugin)) {
                return OperationResult.failure("Saved external script did not start: " + plugin.getClass().getSimpleName());
            }
        }
        return OperationResult.success("Deferred external plugin startup completed.");
    }

    private void finishStartup(OperationResult result) {
        if (closed) {
            startupCompletion.complete(OperationResult.failure("External plugin startup was cancelled."));
            return;
        }
        try {
            applyPendingWatching();
        } catch (RuntimeException failure) {
            log.warn("Could not restore external plugin folder watching ({})", failure.getClass().getSimpleName());
            result = OperationResult.failure("External plugins loaded, but folder watching could not be restored.");
        }
        if (startupCompletion.complete(result) && !closed && eventBus != null) {
            SwingUtilities.invokeLater(() -> {
                if (!closed) {
                    eventBus.post(new ExternalPluginsChanged());
                }
            });
        }
    }

    private synchronized void applyPendingWatching() {
        if (!closed && !safeMode && pendingWatching != null) {
            watchingAction().accept(pendingWatching);
            pendingWatching = null;
        }
    }

    public void cancelDeferredStartup(String reason) {
        synchronized (this) {
            if (!deferred || startupCompletion.isDone()) {
                return;
            }
            closed = true;
        }
        startupCompletion.complete(OperationResult.failure(reason));
        shutdown();
    }

    CompletableFuture<OperationResult> afterStartup(Supplier<CompletableFuture<OperationResult>> action) {
        if (closed) {
            return CompletableFuture.completedFuture(OperationResult.failure("External plugin loading is closed."));
        }
        if (deferred && !startupCompletion.isDone()) {
            // Never occupy the existing loader's worker while waiting for that same worker's initial scan.
            return startupCompletion.thenCompose(ignored -> afterStartup(action));
        }
        synchronized (this) {
            if (closed) {
                return CompletableFuture.completedFuture(OperationResult.failure("External plugin loading is closed."));
            }
            return action.get();
        }
    }

    public Path getPluginDirectory() {
        Path configured = configuredPluginDirectory(null);
        return configured != null ? configured : live().getPluginDirectory();
    }

    Path configuredPluginDirectory(Path fallback) {
        if (deferred && !startupCompletion.isDone()) {
            try {
                String configured = config.getConfiguration("microbotPluginManager", "pluginDirectory");
                if (configured != null && !configured.trim().isEmpty()) {
                    return Paths.get(configured).toAbsolutePath().normalize();
                }
            } catch (RuntimeException failure) {
                log.debug("Configured external plugin folder is not available yet ({})", failure.getClass().getSimpleName());
            }
        }
        return fallback;
    }

    public List<PluginEntry> getInstalledPlugins() {
        return live().getInstalledPlugins();
    }

    public boolean isWatching() {
        return live().isWatching();
    }

    public String getWatchStatus() {
        return live().getWatchStatus();
    }

    public CompletableFuture<OperationResult> install(Path source) {
        return afterStartup(() -> live().install(source));
    }

    public CompletableFuture<OperationResult> install(Path source, String expectedId) {
        return afterStartup(() -> live().install(source, expectedId));
    }

    CompletableFuture<OperationResult> installHub(Path source, String hubId, String expectedHash) {
        return afterStartup(() -> live().installHub(source, hubId, expectedHash));
    }

    public CompletableFuture<OperationResult> reload(String id) {
        return afterStartup(() -> live().reload(id));
    }

    public CompletableFuture<OperationResult> remove(String id) {
        return afterStartup(() -> live().remove(id));
    }

    CompletableFuture<OperationResult> removeHub(String id) {
        return afterStartup(() -> live().removeHub(id));
    }

    public CompletableFuture<OperationResult> rescan() {
        return afterStartup(() -> live().rescan());
    }

    public CompletableFuture<OperationResult> changePluginDirectory(Path directory) {
        return afterStartup(() -> live().changePluginDirectory(directory));
    }

    public synchronized void setWatching(boolean enabled) {
        if (closed) {
            return;
        }
        if (deferred && !startupCompletion.isDone()) {
            pendingWatching = enabled;
            if (!safeMode) {
                config.setConfiguration("microbotPluginManager", "watchFolder", enabled);
            }
        } else {
            watchingAction().accept(enabled);
        }
    }

    public CompletableFuture<OperationResult> shutdown() {
        CompletableFuture<OperationResult> result;
        synchronized (this) {
            if (shutdownCompletion != null) {
                return shutdownCompletion;
            }
            closed = true;
            shutdownCompletion = new CompletableFuture<>();
            result = shutdownCompletion;
        }
        startupCompletion.complete(OperationResult.failure("Client closed before external plugin startup completed."));
        try {
            shutdownAction().get().whenComplete((outcome, failure) -> {
                result.complete(failure == null ? outcome : OperationResult.failure("External plugin shutdown failed."));
                startupWorker.shutdown();
            });
        } catch (RuntimeException failure) {
            result.complete(OperationResult.failure("External plugin shutdown failed."));
            startupWorker.shutdown();
        }
        return result;
    }
}
