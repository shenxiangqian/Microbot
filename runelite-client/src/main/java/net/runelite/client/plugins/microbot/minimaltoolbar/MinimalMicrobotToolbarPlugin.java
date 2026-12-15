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
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientUI;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Minimal Microbot Toolbar",
	description = "Hides nonessential Microbot toolbar buttons",
	version = "1.0.3",
	enabledByDefault = true
)
public class MinimalMicrobotToolbarPlugin extends Plugin
{
	private static final int REFRESH_INTERVAL_MS = 250;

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
	private Timer refreshTimer;
	private volatile boolean running;

	public MinimalMicrobotToolbarPlugin()
	{
	}

	@Override
	protected void startUp()
	{
		running = true;
		SwingUtilities.invokeLater(this::startRefreshTimer);
	}

	@Override
	protected void shutDown()
	{
		running = false;
		SwingUtilities.invokeLater(this::stopRefreshTimer);
	}

	private void startRefreshTimer()
	{
		if (!running)
		{
			return;
		}

		if (visibilityController == null)
		{
			visibilityController = new ToolbarVisibilityController(
				scriptControlToolbar.getComponent());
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

		if (refreshTimer == null)
		{
			refreshTimer = new Timer(REFRESH_INTERVAL_MS, event -> refreshToolbar());
			refreshTimer.setRepeats(true);
		}

		refreshToolbar();
		refreshTimer.start();
	}

	private void stopRefreshTimer()
	{
		if (refreshTimer != null)
		{
			refreshTimer.stop();
			refreshTimer = null;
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
		scriptLaunchController.onPluginChanged(event);
	}

	private void refreshToolbar()
	{
		if (!running || visibilityController == null)
		{
			return;
		}

		Component root = clientUI.getFrame();
		if (root != null)
		{
			visibilityController.apply(root);
		}
		if (externalScriptListVisibilityController != null)
		{
			externalScriptListVisibilityController.apply();
		}
		scriptLaunchController.synchronizeState();
	}
}
