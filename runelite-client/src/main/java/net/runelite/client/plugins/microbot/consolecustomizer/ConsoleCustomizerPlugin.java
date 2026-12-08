/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import com.google.inject.Provides;
import javax.inject.Inject;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Console Customizer",
	description = "Customizes the embedded log console",
	enabledByDefault = true
)
public class ConsoleCustomizerPlugin extends Plugin
{
	@Inject
	private ConsoleCustomizerConfig config;

	@Inject
	private ConsoleWindowController windowController;

	@Inject
	private ConsoleLogFormatController logFormatController;

	@Inject
	private ConsoleTextWrapController textWrapController;

	@Inject
	private ConsoleLogColorController logColorController;

	@Provides
	ConsoleCustomizerConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ConsoleCustomizerConfig.class);
	}

	@Override
	protected void startUp()
	{
		windowController.start();
		textWrapController.start();
		logColorController.start();
		logFormatController.start(
			config.showLogLevel(),
			config.showLoggerName());
	}

	@Override
	protected void shutDown()
	{
		logFormatController.stop();
		logColorController.stop();
		textWrapController.stop();
		windowController.stop();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (ConsoleCustomizerConfig.GROUP.equals(event.getGroup()))
		{
			logFormatController.update(
				config.showLogLevel(),
				config.showLoggerName());
		}
	}
}
