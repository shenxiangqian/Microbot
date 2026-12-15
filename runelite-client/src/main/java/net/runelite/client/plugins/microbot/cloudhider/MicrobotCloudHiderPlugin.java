/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.cloudhider;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.ui.MicrobotCloudPanel;
import net.runelite.client.plugins.microbot.ui.MicrobotTopLevelConfigPanel;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Hide Microbot Cloud",
	description = "Removes the Microbot Cloud panel from the Microbot sidebar",
	version = "1.1.0",
	enabledByDefault = true,
	hidden = true
)
public class MicrobotCloudHiderPlugin extends Plugin
{
	@Inject
	private Provider<MicrobotTopLevelConfigPanel> topLevelPanelProvider;

	private final CloudPanelController controller = new CloudPanelController(MicrobotCloudPanel.class::isInstance);
	private volatile long generation;
	private volatile boolean running;

	@Override
	protected void startUp()
	{
		running = true;
		long expectedGeneration = ++generation;
		SwingUtilities.invokeLater(() ->
		{
			if (running && generation == expectedGeneration)
			{
				controller.start(topLevelPanelProvider.get());
			}
		});
	}

	@Override
	protected void shutDown()
	{
		running = false;
		long expectedGeneration = ++generation;
		SwingUtilities.invokeLater(() ->
		{
			if (!running && generation == expectedGeneration)
			{
				controller.stop();
			}
		});
	}
}
