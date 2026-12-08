/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.Objects;

final class LevelAwarePatternLayout extends PatternLayout
{
	private final ConsoleLogColorRegistry colorRegistry;

	LevelAwarePatternLayout(ConsoleLogColorRegistry colorRegistry)
	{
		this.colorRegistry = Objects.requireNonNull(colorRegistry);
	}

	@Override
	public String doLayout(ILoggingEvent event)
	{
		String formatted = super.doLayout(event);
		colorRegistry.record(formatted, event == null ? null : event.getLevel());
		return formatted;
	}

	boolean uses(ConsoleLogColorRegistry registry)
	{
		return colorRegistry == registry;
	}
}
