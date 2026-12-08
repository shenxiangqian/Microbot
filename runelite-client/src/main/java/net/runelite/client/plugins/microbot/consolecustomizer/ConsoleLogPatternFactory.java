/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

final class ConsoleLogPatternFactory
{
	private static final String TIME = "%d{HH:mm:ss} ";
	private static final String LEVEL = "%-5level ";
	private static final String LOGGER = "%logger{36} - ";
	private static final String MESSAGE = "%msg%n";

	private ConsoleLogPatternFactory()
	{
	}

	static String create(boolean showLogLevel, boolean showLoggerName)
	{
		StringBuilder pattern = new StringBuilder(TIME);
		if (showLogLevel)
		{
			pattern.append(LEVEL);
		}
		if (showLoggerName)
		{
			pattern.append(LOGGER);
		}
		return pattern.append(MESSAGE).toString();
	}
}
