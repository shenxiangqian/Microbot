package com.dsbot.accounts;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.FileAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import net.runelite.client.ui.ConsoleLogAppender;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClientWarningLogTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();
	private LoggerContext context;
	private ConsoleLogAppender console;

	@Before
	public void setUp()
	{
		context = (LoggerContext) LoggerFactory.getILoggerFactory();
		context.reset();
		console = new ConsoleLogAppender();
		console.setContext(context);
		console.start();
		context.getLogger("ROOT").addAppender(console);
		ClientWarningLog.flushPending();
		console.list.clear();
	}

	@After
	public void tearDown()
	{
		context.getLogger("ROOT").addAppender(console);
		console.start();
		ClientWarningLog.flushPending();
		context.reset();
	}

	@Test
	public void warningReachesConsoleWithoutGoingThroughFileAppender() throws Exception
	{
		Path file = temporary.getRoot().toPath().resolve("normal-client.log");
		PatternLayoutEncoder encoder = new PatternLayoutEncoder();
		encoder.setContext(context);
		encoder.setPattern("%level %msg%n");
		encoder.start();
		FileAppender<ILoggingEvent> disk = new FileAppender<>();
		disk.setContext(context);
		disk.setFile(file.toString());
		disk.setEncoder(encoder);
		disk.start();
		context.getLogger("ROOT").addAppender(disk);
		ClientWarningLog.warn("READ path=ACCOUNT_HOME/preferences.dat bytes=4");
		assertEquals(1, console.list.size());
		assertEquals(Level.WARN, console.list.get(0).getLevel());
		assertTrue(console.list.get(0).getFormattedMessage().contains("READ path="));
		assertEquals("", Files.readString(file));
		context.getLogger("normal.client").warn("ordinary client logging still works");
		assertTrue(Files.readString(file).contains("ordinary client logging still works"));
		disk.stop();
	}

	@Test
	public void earlyEventsReplayWhenConsoleIsInstalledWithoutDuplicating()
	{
		context.getLogger("ROOT").detachAppender(console);
		ClientWarningLog.warn("early preference event");
		assertTrue(console.list.isEmpty());
		context.getLogger("ROOT").addAppender(console);
		ClientWarningLog.flushPending();
		ClientWarningLog.flushPending();
		assertEquals(1, console.list.size());
		assertEquals("early preference event", console.list.get(0).getFormattedMessage());
	}

	@Test
	public void consoleBufferIsBoundedAndReportsDroppedEvents()
	{
		context.getLogger("ROOT").detachAppender(console);
		for (int index = 0; index < 1100; index++)
		{
			ClientWarningLog.warn("queued event " + index);
		}
		context.getLogger("ROOT").addAppender(console);
		ClientWarningLog.flushPending();
		assertEquals(1025, console.list.size());
		assertTrue(console.list.get(0).getFormattedMessage().contains("76 earlier messages"));
		assertFalse(console.list.stream().anyMatch(event -> "queued event 0".equals(event.getFormattedMessage())));
		assertTrue(console.list.stream().allMatch(event -> Level.WARN.equals(event.getLevel())));
	}

	@Test
	public void contextResetAndConsoleReplacementDoNotLoseRouting()
	{
		ClientWarningLog.warn("before reset");
		context.reset();
		ClientWarningLog.warn("after reset");
		ConsoleLogAppender replacement = new ConsoleLogAppender();
		replacement.setContext(context);
		replacement.start();
		context.getLogger("ROOT").addAppender(replacement);
		ClientWarningLog.flushPending();
		assertEquals(1, console.list.size());
		assertEquals(1, replacement.list.size());
		assertEquals("after reset", replacement.list.get(0).getFormattedMessage());
	}
}
