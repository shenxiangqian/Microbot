package net.runelite.client.ui;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Test-only console endpoint; production uses the real client's embedded-console appender. */
public final class ConsoleLogAppender extends ListAppender<ILoggingEvent>
{
	@Override
	protected synchronized void append(ILoggingEvent event)
	{
		super.append(event);
		notifyAll();
	}

	public synchronized java.util.List<ILoggingEvent> events()
	{
		return new java.util.ArrayList<>(list);
	}
}
