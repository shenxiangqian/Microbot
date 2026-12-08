/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(ConsoleCustomizerConfig.GROUP)
public interface ConsoleCustomizerConfig extends Config
{
	String GROUP = "consolecustomizer";

	@ConfigItem(
		keyName = "showLogLevel",
		name = "显示日志等级",
		description = "在内嵌日志框中显示 INFO、WARN、ERROR 等日志等级",
		position = 0
	)
	default boolean showLogLevel()
	{
		return false;
	}

	@ConfigItem(
		keyName = "showLoggerName",
		name = "显示日志类名",
		description = "在内嵌日志框中显示产生日志的类名",
		position = 1
	)
	default boolean showLoggerName()
	{
		return false;
	}
}
