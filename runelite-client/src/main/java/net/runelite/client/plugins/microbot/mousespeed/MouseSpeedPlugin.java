/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.mousespeed;

import javax.inject.Inject;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.ScriptStarted;
import net.runelite.client.plugins.microbot.externalplugins.PluginResources;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.NaturalMouse;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Mouse Speed Service",
	description = "Provides a process-wide natural mouse speed override",
	alwaysOn = true,
	//hidden = true,
	priority = true
)
public class MouseSpeedPlugin extends Plugin
{
	private static final int SCRIPT_CHECK_INTERVAL_MS = 250;
	private static final int IDLE_CHECKS_BEFORE_RESET = 4;

	@Inject
	private SpeedControlledNaturalMouse controlledNaturalMouse;

	@Inject
	private PluginManager pluginManager;

	private NaturalMouse originalNaturalMouse;
	private Timer scriptCheckTimer;
	private int idleChecks;

	@Override
	protected void startUp()
	{
		originalNaturalMouse = Microbot.naturalMouse;
		if (originalNaturalMouse != null
			&& originalNaturalMouse != controlledNaturalMouse)
		{
			controlledNaturalMouse.setFlows(originalNaturalMouse.getFlows());
		}
		Microbot.naturalMouse = controlledNaturalMouse;

		SwingUtilities.invokeLater(this::startScriptCheckTimer);
	}

	@Override
	protected void shutDown()
	{
		MouseSpeedService.reset();
		SwingUtilities.invokeLater(this::stopScriptCheckTimer);
		if (Microbot.naturalMouse == controlledNaturalMouse
			&& originalNaturalMouse != null)
		{
			Microbot.naturalMouse = originalNaturalMouse;
		}
		originalNaturalMouse = null;
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		SwingUtilities.invokeLater(this::checkScriptState);
	}

	@Subscribe
	public void onScriptStarted(ScriptStarted event)
	{
		idleChecks = 0;
	}

	private void startScriptCheckTimer()
	{
		if (scriptCheckTimer == null)
		{
			scriptCheckTimer = new Timer(
				SCRIPT_CHECK_INTERVAL_MS,
				event -> checkScriptState());
			scriptCheckTimer.setRepeats(true);
		}
		checkScriptState();
		scriptCheckTimer.start();
	}

	private void stopScriptCheckTimer()
	{
		if (scriptCheckTimer != null)
		{
			scriptCheckTimer.stop();
			scriptCheckTimer = null;
		}
		idleChecks = 0;
	}

	private void checkScriptState()
	{
		if (!MouseSpeedService.isActive())
		{
			idleChecks = 0;
			return;
		}

		boolean running = pluginManager.getPlugins().stream()
			.filter(pluginManager::isPluginActive)
			.anyMatch(plugin -> PluginResources.hasRunningScript(
				plugin.getClass().getClassLoader()));
		if (running)
		{
			idleChecks = 0;
			return;
		}

		if (++idleChecks >= IDLE_CHECKS_BEFORE_RESET)
		{
			MouseSpeedService.reset();
			idleChecks = 0;
		}
	}
}
