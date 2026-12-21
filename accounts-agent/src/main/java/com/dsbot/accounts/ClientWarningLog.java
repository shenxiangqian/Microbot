package com.dsbot.accounts;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Sends WARN events exclusively to the client's embedded console, never to file appenders. */
final class ClientWarningLog
{
	private static final int MAX_PENDING = 1024;
	private static final Deque<Entry> PENDING = new ArrayDeque<>();
	private static long dropped;
	private static ScheduledExecutorService retryWorker;

	private ClientWarningLog()
	{
	}

	static synchronized void warn(String message)
	{
		if (PENDING.size() == MAX_PENDING)
		{
			PENDING.removeFirst();
			dropped++;
		}
		PENDING.addLast(new Entry(message, System.currentTimeMillis()));
		flushPending();
		if (!PENDING.isEmpty() && retryWorker == null)
		{
			try
			{
				retryWorker = Executors.newSingleThreadScheduledExecutor(task ->
				{
					Thread thread = new Thread(task, "accounts-console-ready");
					thread.setDaemon(true);
					return thread;
				});
				retryWorker.scheduleWithFixedDelay(ClientWarningLog::retryPending, 1, 1, TimeUnit.SECONDS);
			}
			catch (RuntimeException ignored)
			{
				if (retryWorker != null)
				{
					retryWorker.shutdown();
					retryWorker = null;
				}
			}
		}
	}

	private static synchronized void retryPending()
	{
		flushPending();
		if (PENDING.isEmpty() && retryWorker != null)
		{
			retryWorker.shutdown();
			retryWorker = null;
		}
	}

	static synchronized void flushPending()
	{
		if (PENDING.isEmpty() && dropped == 0)
		{
			return;
		}
		try
		{
			ClassLoader loader = ClientWarningLog.class.getClassLoader();
			Class<?> factory = Class.forName("org.slf4j.LoggerFactory", true, loader);
			Object context = factory.getMethod("getILoggerFactory").invoke(null);
			Class<?> contextType = Class.forName("ch.qos.logback.classic.LoggerContext", false, loader);
			if (!contextType.isInstance(context))
			{
				return;
			}
			Class<?> loggerType = Class.forName("ch.qos.logback.classic.Logger", false, loader);
			Class<?> levelType = Class.forName("ch.qos.logback.classic.Level", false, loader);
			Class<?> appenderType = Class.forName("ch.qos.logback.core.Appender", false, loader);
			Object root = contextType.getMethod("getLogger", String.class).invoke(context, "ROOT");
			Iterator<?> appenders = (Iterator<?>) loggerType.getMethod("iteratorForAppenders").invoke(root);
			List<Object> consoles = new ArrayList<>();
			while (appenders.hasNext())
			{
				Object appender = appenders.next();
				if ("net.runelite.client.ui.ConsoleLogAppender".equals(appender.getClass().getName())
					&& Boolean.TRUE.equals(appenderType.getMethod("isStarted").invoke(appender)))
				{
					consoles.add(appender);
				}
			}
			if (consoles.isEmpty())
			{
				return;
			}
			Class<?> eventType = Class.forName("ch.qos.logback.classic.spi.LoggingEvent", false, loader);
			Constructor<?> constructor = eventType.getConstructor(String.class, loggerType, levelType,
				String.class, Throwable.class, Object[].class);
			Object logger = contextType.getMethod("getLogger", String.class).invoke(context,
				"com.dsbot.accounts.preferences");
			Object warning = levelType.getField("WARN").get(null);
			Method append = appenderType.getMethod("doAppend", Object.class);
			if (dropped != 0)
			{
				Entry summary = new Entry("ACCOUNTS_PREFERENCES_TRACE_DROPPED: " + dropped
					+ " earlier messages exceeded the console startup buffer.", System.currentTimeMillis());
				deliver(summary, constructor, eventType, logger, warning, append, consoles);
				dropped = 0;
			}
			while (!PENDING.isEmpty())
			{
				deliver(PENDING.getFirst(), constructor, eventType, logger, warning, append, consoles);
				PENDING.removeFirst();
			}
		}
		catch (ReflectiveOperationException | RuntimeException | LinkageError ignored)
		{
			// The UI may not exist yet. Retry from the tracer's worker; never fall back to disk/stdout.
		}
	}

	private static void deliver(Entry entry, Constructor<?> constructor, Class<?> eventType,
		Object logger, Object warning, Method append, List<Object> consoles) throws ReflectiveOperationException
	{
		Object event = constructor.newInstance(ClientWarningLog.class.getName(), logger, warning,
			entry.message, null, null);
		eventType.getMethod("setTimeStamp", long.class).invoke(event, entry.timestamp);
		eventType.getMethod("prepareForDeferredProcessing").invoke(event);
		for (Object console : consoles)
		{
			append.invoke(console, event);
		}
	}

	private static final class Entry
	{
		private final String message;
		private final long timestamp;

		private Entry(String message, long timestamp)
		{
			this.message = message;
			this.timestamp = timestamp;
		}
	}
}
