/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.inject.Singleton;

/**
 * Filters complete console events without changing other Logback appenders.
 * Configuration is prepared once and published atomically to logging threads.
 */
@Singleton
final class ConsoleLogKeywordFilter
{
	private volatile Settings settings = new Settings(false, false, List.of());

	void update(boolean enabled, String keywords, boolean caseSensitive)
	{
		String effectiveKeywords = keywords == null || keywords.isBlank()
			? ConsoleCustomizerConfig.DEFAULT_FILTER_KEYWORDS : keywords;
		Set<String> parsedKeywords = new LinkedHashSet<>();
		for (String line : effectiveKeywords.split("\\R"))
		{
			String keyword = line.trim();
			if (!keyword.isEmpty())
			{
				parsedKeywords.add(caseSensitive ? keyword : keyword.toLowerCase(Locale.ROOT));
			}
		}
		settings = new Settings(enabled, caseSensitive, List.copyOf(parsedKeywords));
	}

	boolean shouldHide(ILoggingEvent event)
	{
		Settings current = settings;
		if (event == null || !current.enabled || current.keywords.isEmpty())
		{
			return false;
		}
		if (matches(event.getFormattedMessage(), current))
		{
			return true;
		}

		IThrowableProxy throwable = event.getThrowableProxy();
		return throwable != null && matches(ThrowableProxyUtil.asString(throwable), current);
	}

	private static boolean matches(String text, Settings settings)
	{
		if (text == null || text.isEmpty())
		{
			return false;
		}
		String candidate = settings.caseSensitive ? text : text.toLowerCase(Locale.ROOT);
		for (String keyword : settings.keywords)
		{
			if (candidate.contains(keyword))
			{
				return true;
			}
		}
		return false;
	}

	private static final class Settings
	{
		private final boolean enabled;
		private final boolean caseSensitive;
		private final List<String> keywords;

		private Settings(boolean enabled, boolean caseSensitive, List<String> keywords)
		{
			this.enabled = enabled;
			this.caseSensitive = caseSensitive;
			this.keywords = keywords;
		}
	}
}
