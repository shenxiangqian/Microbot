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
	private final ConsoleLogKeywordFilter keywordFilter;

	LevelAwarePatternLayout(ConsoleLogColorRegistry colorRegistry)
	{
		this(colorRegistry, new ConsoleLogKeywordFilter());
	}

	LevelAwarePatternLayout(
		ConsoleLogColorRegistry colorRegistry,
		ConsoleLogKeywordFilter keywordFilter)
	{
		this.colorRegistry = Objects.requireNonNull(colorRegistry);
		this.keywordFilter = Objects.requireNonNull(keywordFilter);
	}

	@Override
	public String doLayout(ILoggingEvent event)
	{
		if (keywordFilter.shouldHide(event))
		{
			return "";
		}
		String formatted = super.doLayout(event);
		colorRegistry.record(formatted, event == null ? null : event.getLevel());
		return formatted;
	}

	boolean uses(ConsoleLogColorRegistry registry, ConsoleLogKeywordFilter filter)
	{
		return colorRegistry == registry && keywordFilter == filter;
	}
}
