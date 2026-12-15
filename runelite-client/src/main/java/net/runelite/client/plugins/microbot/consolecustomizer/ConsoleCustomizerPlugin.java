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
	version = "1.2.0",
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

	@Inject
	private ConsoleLogKeywordFilter logKeywordFilter;

	@Provides
	ConsoleCustomizerConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ConsoleCustomizerConfig.class);
	}

	@Override
	protected void startUp()
	{
		updateLogFilter();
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
		logKeywordFilter.update(false, "", false);
		logColorController.stop();
		textWrapController.stop();
		windowController.stop();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (ConsoleCustomizerConfig.GROUP.equals(event.getGroup()))
		{
			updateLogFilter();
			logFormatController.update(
				config.showLogLevel(),
				config.showLoggerName());
		}
	}

	private void updateLogFilter()
	{
		logKeywordFilter.update(
			config.filterEnabled(),
			config.filterKeywords(),
			config.filterCaseSensitive());
	}
}
