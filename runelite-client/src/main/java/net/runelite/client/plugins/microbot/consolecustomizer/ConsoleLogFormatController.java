/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.LoggerContextListener;
import ch.qos.logback.core.AppenderBase;
import java.lang.reflect.Field;
import java.util.Objects;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.ClientUI;

@Slf4j
@Singleton
final class ConsoleLogFormatController
{
	private static final int DISCOVERY_INTERVAL_MS = 1000;
	private static final int MAX_DISCOVERY_ATTEMPTS = 60;
	private static final String APPENDER_FIELD = "consoleLogAppender";
	private static final String LAYOUT_FIELD = "layout";

	private final Object clientUi;
	private final ConsoleLogColorRegistry colorRegistry;
	private final ConsoleLogKeywordFilter keywordFilter;
	private final LoggerContextListener resetListener = new LoggerContextListener()
	{
		@Override
		public boolean isResetResistant()
		{
			return true;
		}

		@Override
		public void onReset(LoggerContext context)
		{
			queueRefreshAfterReset();
		}

		@Override
		public void onStart(LoggerContext context)
		{
			queueRefreshAfterReset();
		}

		@Override
		public void onStop(LoggerContext context)
		{
		}

		@Override
		public void onLevelChange(Logger logger, Level level)
		{
		}
	};
	private Timer discoveryTimer;
	private LoggerContext loggingContext;
	private int discoveryAttempts;
	private long generation;
	private boolean resetRefreshQueued;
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

	synchronized void start(boolean showLogLevel, boolean showLoggerName)
	{
		if (!running)
		{
			generation++;
			discoveryAttempts = 0;
		}
		running = true;
		update(showLogLevel, showLoggerName);
	}

	synchronized void update(boolean showLogLevel, boolean showLoggerName)
	{
		desiredPattern = ConsoleLogPatternFactory.create(showLogLevel, showLoggerName);
		if (running)
		{
			refresh();
		}
	}

	synchronized void stop()
	{
		running = false;
		generation++;
		resetRefreshQueued = false;
		stopDiscovery();
		if (loggingContext != null)
		{
			loggingContext.removeListener(resetListener);
			loggingContext = null;
		}
		restoreOriginalPattern();
		currentAppender = null;
		originalPattern = null;
	}

	private synchronized void queueRefreshAfterReset()
	{
		if (!running || resetRefreshQueued)
		{
			return;
		}
		resetRefreshQueued = true;
		long expectedGeneration = generation;
		// A reset restarts the upstream appender and replaces its private layout. Wait until
		// the reset has unwound instead of mutating Logback's listeners from inside its callback.
		SwingUtilities.invokeLater(() ->
		{
			synchronized (ConsoleLogFormatController.this)
			{
				if (running && generation == expectedGeneration)
				{
					resetRefreshQueued = false;
					refresh();
				}
			}
		});
	}

	synchronized void refresh()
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
				discoverLater();
				return;
			}

			PatternLayout currentLayout = readLayout(appender);
			if (currentLayout == null)
			{
				discoverLater();
				return;
			}

			if (appender != currentAppender)
			{
				restoreOriginalPattern();
				currentAppender = appender;
				originalPattern = currentLayout.getPattern();
			}
			if (((AppenderBase<?>) appender).getContext() instanceof LoggerContext)
			{
				LoggerContext context = (LoggerContext) ((AppenderBase<?>) appender).getContext();
				if (context != loggingContext)
				{
					if (loggingContext != null)
					{
						loggingContext.removeListener(resetListener);
					}
					loggingContext = context;
					context.addListener(resetListener);
				}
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
			stopDiscovery();
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			logReflectionWarning(ex);
		}
	}

	private void discoverLater()
	{
		if (discoveryTimer != null || discoveryAttempts >= MAX_DISCOVERY_ATTEMPTS)
		{
			return;
		}
		long expectedGeneration = generation;
		discoveryTimer = new Timer(DISCOVERY_INTERVAL_MS, event ->
		{
			synchronized (ConsoleLogFormatController.this)
			{
				if (!running || generation != expectedGeneration)
				{
					return;
				}
				if (++discoveryAttempts >= MAX_DISCOVERY_ATTEMPTS)
				{
					stopDiscovery();
				}
				refresh();
			}
		});
		discoveryTimer.start();
	}

	private void stopDiscovery()
	{
		if (discoveryTimer != null)
		{
			discoveryTimer.stop();
			discoveryTimer = null;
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
