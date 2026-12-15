package net.runelite.client.plugins.microbot.externalplugins;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;

/** Adds a startup barrier around the original artifact manager without copying its implementation. */
@Singleton
public final class DeferredLivePluginManager extends LivePluginManager {
    private final Provider<DeferredExternalPluginCoordinator> coordinator;

    @Inject
    public DeferredLivePluginManager(PluginManager plugins, ConfigManager config, EventBus events,
            @Named("safeMode") boolean safeMode, Provider<DeferredExternalPluginCoordinator> coordinator) {
        super(plugins, config, events, safeMode);
        this.coordinator = coordinator;
    }

    DeferredLivePluginManager(PluginManager plugins, ConfigManager config, EventBus events,
            @Named("safeMode") boolean safeMode, Path directory,
            Provider<DeferredExternalPluginCoordinator> coordinator) {
        super(plugins, config, events, safeMode, directory);
        this.coordinator = coordinator;
    }

    @Inject
    void bindOriginalLifecycle() {
        coordinator.get().bindOriginalLifecycle(super::loadAtStartup, super::shutdown, super::setWatching);
    }

    @Override
    public Path getPluginDirectory() {
        return coordinator.get().configuredPluginDirectory(super.getPluginDirectory());
    }

    @Override
    public CompletableFuture<OperationResult> install(Path source) {
        return coordinator.get().afterStartup(() -> super.install(source, null));
    }

    @Override
    public CompletableFuture<OperationResult> install(Path source, String expectedId) {
        return coordinator.get().afterStartup(() -> super.install(source, expectedId));
    }

    @Override
    CompletableFuture<OperationResult> installHub(Path source, String hubId, String expectedHash) {
        return coordinator.get().afterStartup(() -> super.installHub(source, hubId, expectedHash));
    }

    @Override
    public CompletableFuture<OperationResult> reload(String id) {
        return coordinator.get().afterStartup(() -> super.reload(id));
    }

    @Override
    public CompletableFuture<OperationResult> remove(String id) {
        return coordinator.get().afterStartup(() -> super.remove(id));
    }

    @Override
    CompletableFuture<OperationResult> removeHub(String hubId) {
        return coordinator.get().afterStartup(() -> super.removeHub(hubId));
    }

    @Override
    public CompletableFuture<OperationResult> rescan() {
        return coordinator.get().afterStartup(super::rescan);
    }

    @Override
    public CompletableFuture<OperationResult> changePluginDirectory(Path directory) {
        return coordinator.get().afterStartup(() -> super.changePluginDirectory(directory));
    }

    @Override
    public void setWatching(boolean enabled) {
        coordinator.get().setWatching(enabled);
    }

    @Override
    public CompletableFuture<OperationResult> shutdown() {
        return coordinator.get().shutdown();
    }

    @Override
    void setLoadPolicy(LoadPolicy policy) {
        super.setLoadPolicy(new LoadPolicy() {
            @Override
            public String blockReason(String internalName, PluginDescriptor descriptor) {
                return policy == null ? null : policy.blockReason(internalName, descriptor);
            }

            @Override
            public void blocked(String internalName, String version, String phase, String reason) {
                coordinator.get().onPluginLoadFailure(internalName, phase, reason);
                if (policy != null) {
                    policy.blocked(internalName, version, phase, reason);
                }
            }

            @Override
            public void loaded(String internalName) {
                if (policy != null) {
                    policy.loaded(internalName);
                }
            }
        });
    }
}
