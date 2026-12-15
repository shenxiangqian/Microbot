/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.core.AppenderBase;
import java.lang.reflect.Field;
import java.util.Objects;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.Timer;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.ClientUI;

@Slf4j
@Singleton
final class ConsoleLogFormatController
{
	private static final int REFRESH_INTERVAL_MS = 500;
	private static final String APPENDER_FIELD = "consoleLogAppender";
	private static final String LAYOUT_FIELD = "layout";

	private final Object clientUi;
	private final ConsoleLogColorRegistry colorRegistry;
	private final ConsoleLogKeywordFilter keywordFilter;
	private Timer refreshTimer;
	private Object currentAppender;
	private String originalPattern;
	private String desiredPattern;
	private boolean running;
	private boolean reflectionWarningLogged;

	@Inject
	ConsoleLogFormatController(
		ClientUI clientUi,
		ConsoleLogColorRegistry colorRegistry,
		ConsoleLogKeywordFilter keywordFilter)
	{
		this((Object) clientUi, colorRegistry, keywordFilter);
	}

	ConsoleLogFormatController(Object clientUi)
	{
		this(clientUi, new ConsoleLogColorRegistry());
	}

	ConsoleLogFormatController(
		Object clientUi,
		ConsoleLogColorRegistry colorRegistry)
	{
		this(clientUi, colorRegistry, new ConsoleLogKeywordFilter());
	}

	ConsoleLogFormatController(
		Object clientUi,
		ConsoleLogColorRegistry colorRegistry,
		ConsoleLogKeywordFilter keywordFilter)
	{
		this.clientUi = Objects.requireNonNull(clientUi);
		this.colorRegistry = Objects.requireNonNull(colorRegistry);
		this.keywordFilter = Objects.requireNonNull(keywordFilter);
	}

	void start(boolean showLogLevel, boolean showLoggerName)
	{
		running = true;
		update(showLogLevel, showLoggerName);
		if (refreshTimer == null)
		{
			refreshTimer = new Timer(REFRESH_INTERVAL_MS, event -> refresh());
			refreshTimer.setRepeats(true);
		}
		refreshTimer.start();
	}

	void update(boolean showLogLevel, boolean showLoggerName)
	{
		desiredPattern = ConsoleLogPatternFactory.create(showLogLevel, showLoggerName);
		if (running)
		{
			refresh();
		}
	}

	void stop()
	{
		running = false;
		if (refreshTimer != null)
		{
			refreshTimer.stop();
			refreshTimer = null;
		}
		restoreOriginalPattern();
		currentAppender = null;
		originalPattern = null;
	}

	void refresh()
	{
		if (!running || desiredPattern == null)
		{
			return;
		}

		try
		{
			Object appender = readField(clientUi, APPENDER_FIELD);
			if (!(appender instanceof AppenderBase))
			{
				return;
			}

			PatternLayout currentLayout = readLayout(appender);
			if (currentLayout == null)
			{
				return;
			}

			if (appender != currentAppender)
			{
				currentAppender = appender;
				originalPattern = currentLayout.getPattern();
			}
			if (!desiredPattern.equals(currentLayout.getPattern())
				|| !(currentLayout instanceof LevelAwarePatternLayout)
				|| !((LevelAwarePatternLayout) currentLayout).uses(colorRegistry, keywordFilter))
			{
				writeLayout(
					appender,
					createTrackedLayout(
						(AppenderBase<?>) appender,
						desiredPattern));
			}
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			logReflectionWarning(ex);
		}
	}

	private void restoreOriginalPattern()
	{
		if (!(currentAppender instanceof AppenderBase) || originalPattern == null)
		{
			return;
		}
		try
		{
			writeLayout(
				currentAppender,
				createPlainLayout(
					(AppenderBase<?>) currentAppender,
					originalPattern));
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			logReflectionWarning(ex);
		}
	}

	private PatternLayout createTrackedLayout(
		AppenderBase<?> appender,
		String pattern)
	{
		PatternLayout layout = new LevelAwarePatternLayout(colorRegistry, keywordFilter);
		configureLayout(layout, appender, pattern);
		return layout;
	}

	private static PatternLayout createPlainLayout(
		AppenderBase<?> appender,
		String pattern)
	{
		PatternLayout layout = new PatternLayout();
		configureLayout(layout, appender, pattern);
		return layout;
	}

	private static void configureLayout(
		PatternLayout layout,
		AppenderBase<?> appender,
		String pattern)
	{
		layout.setContext(appender.getContext());
		layout.setPattern(pattern);
		layout.start();
	}

	private static PatternLayout readLayout(Object appender)
		throws ReflectiveOperationException
	{
		Object layout = readField(appender, LAYOUT_FIELD);
		return layout instanceof PatternLayout ? (PatternLayout) layout : null;
	}

	private static void writeLayout(Object appender, PatternLayout layout)
		throws ReflectiveOperationException
	{
		Field field = findField(appender.getClass(), LAYOUT_FIELD);
		field.setAccessible(true);
		field.set(appender, layout);
	}

	private static Object readField(Object target, String name)
		throws ReflectiveOperationException
	{
		Field field = findField(target.getClass(), name);
		field.setAccessible(true);
		return field.get(target);
	}

	private static Field findField(Class<?> type, String name)
		throws NoSuchFieldException
	{
		for (Class<?> current = type; current != null; current = current.getSuperclass())
		{
			try
			{
				return current.getDeclaredField(name);
			}
			catch (NoSuchFieldException ignored)
			{
				// Continue through the hierarchy for test adapters and future subclasses.
			}
		}
		throw new NoSuchFieldException(name);
	}

	private void logReflectionWarning(Exception ex)
	{
		if (!reflectionWarningLogged)
		{
			reflectionWarningLogged = true;
			log.warn("Unable to customize the embedded console log format", ex);
		}
	}
}
