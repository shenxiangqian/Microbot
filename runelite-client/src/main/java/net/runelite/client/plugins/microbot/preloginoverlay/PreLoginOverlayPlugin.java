/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Canvas;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.ScriptStarted;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Pre-Login Script Canvas",
	description = "Renders the active Microbot script canvas on the login screen",
	version = "1.1.1",
	tags = {"microbot", "script", "overlay", "canvas", "login"},
	enabledByDefault = true
)
public class PreLoginOverlayPlugin extends Plugin
{
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ScriptOverlayLocator overlayLocator;

	@Inject
	private PreLoginOverlayController controller;

	@Override
	protected void startUp()
	{
		SwingUtilities.invokeLater(controller::start);
		clientThread.invokeLater(() -> publishClientState(client.getCanvas()));
	}

	@Override
	protected void shutDown()
	{
		overlayLocator.clearPreferredScript();
		SwingUtilities.invokeLater(controller::stop);
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		controller.setGameState(event.getGameState(), client.getCanvas());
	}

	@Subscribe
	public void onScriptStarted(ScriptStarted event)
	{
		overlayLocator.setPreferredScript(event.getScript());
		controller.requestRefresh();
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		controller.requestRefresh();
	}

	private void publishClientState(Canvas canvas)
	{
		controller.setGameState(client.getGameState(), canvas);
	}
}
