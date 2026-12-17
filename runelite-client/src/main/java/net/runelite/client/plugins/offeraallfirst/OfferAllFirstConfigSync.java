/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.offeraallfirst;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.events.ConfigChanged;

/** Synchronizes settings on demand. File operations run on a serial background executor. */
@Singleton
class OfferAllFirstConfigSync
{
	private final OfferAllFirstConfig config;
	private final ConfigManager configManager;
	private final ClientThread clientThread;
	private final OfferAllFirstSharedConfigStore store;
	private final Executor ioExecutor;
	private CompletableFuture<Void> pendingIo = CompletableFuture.completedFuture(null);
	private final Map<String, Long> localVersions = new HashMap<>();
	private boolean running;
	private boolean applyingSharedConfig;
	private long session;
	private long latestRequest;
	private Long profileId;

	@Inject
	OfferAllFirstConfigSync(OfferAllFirstConfig config, ConfigManager configManager,
		ClientThread clientThread, OfferAllFirstSharedConfigStore store, ScheduledExecutorService executor)
	{
		this(config, configManager, clientThread, store, (Executor) executor);
	}

	OfferAllFirstConfigSync(OfferAllFirstConfig config, ConfigManager configManager,
		ClientThread clientThread, OfferAllFirstSharedConfigStore store, Executor executor)
	{
		this.config = config;
		this.configManager = configManager;
		this.clientThread = clientThread;
		this.store = store;
		ioExecutor = executor;
	}

	synchronized void start()
	{
		if (running)
		{
			return;
		}
		running = true;
		++session;
		profileId = currentProfileId();
		localVersions.clear();
		requestSync();
	}

	synchronized void stop()
	{
		running = false;
		++session;
		// Already accepted writes still finish; queued reads cannot change a stopped plugin.
	}

	synchronized void onProfileChanged()
	{
		if (running)
		{
			++session;
			profileId = currentProfileId();
			localVersions.clear();
			requestSync();
		}
	}

	synchronized void onConfigChanged(ConfigChanged event)
	{
		if (!running || applyingSharedConfig || !OfferAllFirstConfig.GROUP.equals(event.getGroup())
			|| event.getProfile() != null || !isSharedKey(event.getKey())
			|| !Objects.equals(profileId, currentProfileId()))
		{
			return;
		}

		final String key = event.getKey();
		localVersions.merge(key, 1L, Long::sum);
		final String value = OfferAllFirstConfig.ONLY_IN_TRADE_KEY.equals(key)
			? Boolean.toString(Boolean.parseBoolean(event.getNewValue()))
			: Objects.requireNonNullElse(event.getNewValue(), "");
		final Map<String, String> defaults = snapshot();
		enqueueIo(() -> store.update(key, value, defaults));
	}

	synchronized void requestSync()
	{
		if (!running || !Objects.equals(profileId, currentProfileId()))
		{
			return;
		}
		final long activeSession = session;
		final long request = ++latestRequest;
		final Long activeProfile = profileId;
		final Map<String, Long> versions = new HashMap<>(localVersions);
		final Map<String, String> defaults = snapshot();
		enqueueIo(() ->
		{
			if (!isActive(activeSession, activeProfile))
			{
				return;
			}
			final Optional<Map<String, String>> shared = store.loadOrCreate(defaults);
			shared.ifPresent(values -> clientThread.invoke(() ->
				apply(activeSession, activeProfile, request, versions, values)));
		});
	}

	private synchronized void enqueueIo(Runnable task)
	{
		// Recover the chain after a failed task so a later bank/trade opening can retry.
		pendingIo = pendingIo.handle((ignored, failure) -> null).thenRunAsync(task, ioExecutor);
	}

	private synchronized void apply(long activeSession, Long activeProfile, long request,
		Map<String, Long> versions, Map<String, String> shared)
	{
		if (!isActive(activeSession, activeProfile) || request != latestRequest)
		{
			return;
		}
		applyingSharedConfig = true;
		try
		{
			final Map<String, String> current = snapshot();
			for (Map.Entry<String, String> entry : shared.entrySet())
			{
				final String key = entry.getKey();
				if (isSharedKey(key) && versions.getOrDefault(key, 0L).equals(localVersions.getOrDefault(key, 0L))
					&& !Objects.equals(current.get(key), entry.getValue()))
				{
					configManager.setConfiguration(OfferAllFirstConfig.GROUP, key, entry.getValue());
				}
			}
		}
		finally
		{
			applyingSharedConfig = false;
		}
	}

	private synchronized boolean isActive(long activeSession, Long activeProfile)
	{
		return running && session == activeSession && Objects.equals(activeProfile, currentProfileId());
	}

	private Long currentProfileId()
	{
		final ConfigProfile current = configManager.getProfile();
		return current == null ? null : current.getId();
	}

	private Map<String, String> snapshot()
	{
		return Map.of(OfferAllFirstConfig.ONLY_IN_TRADE_KEY, Boolean.toString(config.onlyInTrade()),
			OfferAllFirstConfig.CUSTOM_DEPOSIT_AMOUNTS_KEY,
			Objects.requireNonNullElse(config.customDepositAmounts(), ""));
	}

	private static boolean isSharedKey(String key)
	{
		return OfferAllFirstConfig.ONLY_IN_TRADE_KEY.equals(key)
			|| OfferAllFirstConfig.CUSTOM_DEPOSIT_AMOUNTS_KEY.equals(key);
	}
}
