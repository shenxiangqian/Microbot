/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ExternalPluginsChanged;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.ScriptStarted;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientUI;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Minimal Microbot Toolbar",
	description = "Hides nonessential Microbot toolbar buttons",
	version = "1.0.5",
	enabledByDefault = true
)
public class MinimalMicrobotToolbarPlugin extends Plugin
{
	// Pause can be changed through the script API without a lifecycle event.
	// Poll only while managing a script or still discovering the toolbar.
	private static final int FALLBACK_INTERVAL_MS = 2_000;

	@Inject
	private ClientUI clientUI;

	@Inject
	private ScriptControlToolbar scriptControlToolbar;

	@Inject
	private ExternalScriptLaunchController scriptLaunchController;

	@Inject
	private Provider<MicrobotPluginListPanel> pluginListPanelProvider;

	private ToolbarVisibilityController visibilityController;
	private ExternalScriptListVisibilityController
		externalScriptListVisibilityController;
	private MicrobotPluginListPanel pluginListPanel;
	private Timer fallbackTimer;
	private volatile boolean running;
	private volatile long lifecycleGeneration;
	private boolean stateRefreshQueued;

	public MinimalMicrobotToolbarPlugin()
	{
	}

	@Override
	protected void startUp()
	{
		running = true;
		long generation = ++lifecycleGeneration;
		onEdt(() ->
		{
			if (running && generation == lifecycleGeneration)
			{
				startControllers();
			}
		});
	}

	@Override
	protected void shutDown()
	{
		running = false;
		long generation = ++lifecycleGeneration;
		onEdt(() ->
		{
			if (!running && generation == lifecycleGeneration)
			{
				stopControllers();
			}
		});
	}

	private void startControllers()
	{
		// A stop/start pair may overtake a queued callback from an older run.
		if (visibilityController != null)
		{
			stopControllers();
		}

		if (visibilityController == null)
		{
			visibilityController = new ToolbarVisibilityController(
				scriptControlToolbar.getComponent(), this::updateFallbackTimer);
		}
		if (externalScriptListVisibilityController == null)
		{
			pluginListPanel = pluginListPanelProvider.get();
			externalScriptListVisibilityController =
				new ExternalScriptListVisibilityController();
			externalScriptListVisibilityController.start(
				pluginListPanel);
		}
		scriptLaunchController.initialize();
		Component root = clientUI.getFrame();
		if (root != null)
		{
			visibilityController.apply(root);
		}
		updateFallbackTimer();
	}

	private void stopControllers()
	{
		stateRefreshQueued = false;
		if (fallbackTimer != null)
		{
			fallbackTimer.stop();
			fallbackTimer = null;
		}

		scriptLaunchController.shutDown();
		if (externalScriptListVisibilityController != null)
		{
			externalScriptListVisibilityController.stop();
			externalScriptListVisibilityController = null;
		}
		if (pluginListPanel != null)
		{
			pluginListPanel.rebuildPluginList();
			pluginListPanel = null;
		}
		if (visibilityController != null)
		{
			visibilityController.restore();
			visibilityController = null;
		}
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		long generation = lifecycleGeneration;
		onEdt(() ->
		{
			if (running && generation == lifecycleGeneration)
			{
				scriptLaunchController.onPluginChanged(event);
				requestStateRefresh();
			}
		});
	}

	@Subscribe
	public void onScriptStarted(ScriptStarted event)
	{
		queueStateRefresh();
	}

	@Subscribe
	public void onExternalPluginsChanged(ExternalPluginsChanged event)
	{
		queueStateRefresh();
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		queueStateRefresh();
	}

	private void queueStateRefresh()
	{
		long generation = lifecycleGeneration;
		onEdt(() ->
		{
			if (running && generation == lifecycleGeneration)
			{
				requestStateRefresh();
			}
		});
	}

	private void requestStateRefresh()
	{
		if (!running || stateRefreshQueued)
		{
			return;
		}
		stateRefreshQueued = true;
		long generation = lifecycleGeneration;
		SwingUtilities.invokeLater(() ->
		{
			if (!running || generation != lifecycleGeneration)
			{
				return;
			}
			stateRefreshQueued = false;
			scriptLaunchController.synchronizeState();
			updateFallbackTimer();
		});
	}

	private void updateFallbackTimer()
	{
		boolean needed = running && visibilityController != null
			&& (!visibilityController.isDiscovered()
				|| scriptLaunchController.getCurrentPlugin() != null);
		if (!needed)
		{
			if (fallbackTimer != null)
			{
				fallbackTimer.stop();
			}
			return;
		}
		if (fallbackTimer == null)
		{
			fallbackTimer = new Timer(FALLBACK_INTERVAL_MS, event -> pollUnobservedState());
			fallbackTimer.setCoalesce(true);
		}
		fallbackTimer.start();
	}

	private void pollUnobservedState()
	{
		if (!running || visibilityController == null)
		{
			return;
		}
		if (!visibilityController.isDiscovered())
		{
			visibilityController.retryDiscovery(clientUI.getFrame());
		}
		if (scriptLaunchController.getCurrentPlugin() != null)
		{
			// This reads active/pause state; it never traverses the Swing tree.
			scriptLaunchController.synchronizeState();
		}
		updateFallbackTimer();
	}

	private static void onEdt(Runnable action)
	{
		if (SwingUtilities.isEventDispatchThread())
		{
			action.run();
		}
		else
		{
			SwingUtilities.invokeLater(action);
		}
	}
}
