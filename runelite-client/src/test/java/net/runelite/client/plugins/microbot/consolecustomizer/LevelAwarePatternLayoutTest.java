package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.read.ListAppender;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class LevelAwarePatternLayoutTest
{
	private LoggerContext context;
	private ConsoleLogColorRegistry registry;

	@Before
	public void setUp()
	{
		context = new LoggerContext();
		registry = new ConsoleLogColorRegistry();
	}

	@After
	public void tearDown()
	{
		context.stop();
	}

	@Test
	public void retainsRealLevelWhenLevelTextIsHidden()
	{
		LevelAwarePatternLayout layout = createLayout(false);
		String formatted = layout.doLayout(event(
			Level.WARN,
			"careful",
			null));

		assertFalse(formatted.contains("WARN"));
		registry.insert(0, formatted.replace("\r", ""));
		assertSame(Level.WARN, registry.segmentAt(0, 1).getLevel());
	}

	@Test
	public void suppressesAnEntireExceptionEventWithoutBlankLinesOrColorMetadata()
	{
		ConsoleLogKeywordFilter filter = new ConsoleLogKeywordFilter();
		filter.update(true, "hidden cleanup marker", false);
		LevelAwarePatternLayout layout = createLayout(filter);
		IllegalStateException failure = new IllegalStateException("outer failure");
		failure.addSuppressed(new RuntimeException("hidden cleanup marker"));
		String first = layout.doLayout(event(Level.INFO, "visible first", null));
		String hidden = layout.doLayout(event(Level.ERROR, "hidden exception body", failure));
		String second = layout.doLayout(event(Level.WARN, "visible second", null));

		assertEquals("", hidden);
		assertEquals(2, registry.pendingCount());
		String inserted = (first + hidden + second).replace("\r", "");
		registry.insert(0, inserted);
		int secondOffset = first.replace("\r", "").length();
		assertTrue(inserted.substring(secondOffset).contains("visible second"));
		assertFalse(inserted.contains("hidden"));
		assertSame(Level.INFO, registry.segmentAt(0, 1).getLevel());
		assertSame(Level.WARN, registry.segmentAt(secondOffset, secondOffset + 1).getLevel());
		assertEquals(0, registry.pendingCount());
	}

	@Test
	public void disablingTheSharedFilterRestoresOutputAndColorRegistrationImmediately()
	{
		ConsoleLogKeywordFilter filter = new ConsoleLogKeywordFilter();
		filter.update(true, "omit this", false);
		LevelAwarePatternLayout layout = createLayout(filter);
		LoggingEvent event = event(Level.ERROR, "omit this until disabled", null);

		assertEquals("", layout.doLayout(event));
		assertEquals(0, registry.pendingCount());
		filter.update(false, "omit this", false);
		String restored = layout.doLayout(event).replace("\r", "");
		assertTrue(restored.contains("omit this until disabled"));
		assertEquals(1, registry.pendingCount());
		registry.insert(0, restored);
		assertSame(Level.ERROR, registry.segmentAt(0, 1).getLevel());
	}

	@Test
	public void consoleFilteringLeavesOtherAppendersAndOriginalEventsUnchanged()
	{
		ConsoleLogKeywordFilter filter = new ConsoleLogKeywordFilter();
		filter.update(true, "omit this", false);
		LevelAwarePatternLayout layout = createLayout(filter);
		StringBuilder console = new StringBuilder();
		AppenderBase<ILoggingEvent> consoleAppender = new AppenderBase<ILoggingEvent>()
		{
			@Override
			protected void append(ILoggingEvent event)
			{
				console.append(layout.doLayout(event));
			}
		};
		consoleAppender.setContext(context);
		consoleAppender.start();
		ListAppender<ILoggingEvent> otherAppender = new ListAppender<>();
		otherAppender.setContext(context);
		otherAppender.start();
		Logger logger = context.getLogger("isolated.keyword.filter");
		logger.setAdditive(false);
		logger.setLevel(Level.ALL);
		logger.addAppender(consoleAppender);
		logger.addAppender(otherAppender);

		logger.warn("omit {}", "this event");
		logger.error("visible failure");

		assertFalse(console.toString().contains("omit this event"));
		assertTrue(console.toString().contains("visible failure"));
		assertEquals(1, registry.pendingCount());
		assertEquals(2, otherAppender.list.size());
		assertEquals("omit this event", otherAppender.list.get(0).getFormattedMessage());
		assertSame(Level.WARN, otherAppender.list.get(0).getLevel());
	}

	@Test
	public void registersThrowableTextAsPartOfErrorEvent()
	{
		LevelAwarePatternLayout layout = createLayout(false);
		String formatted = layout.doLayout(event(
			Level.ERROR,
			"failed",
			new IllegalStateException("boom")));

		assertTrue(formatted.contains("IllegalStateException: boom"));
		registry.insert(0, formatted.replace("\r", ""));
		int stackOffset = formatted.indexOf("IllegalStateException");
		assertSame(
			Level.ERROR,
			registry.segmentAt(stackOffset, stackOffset + 1).getLevel());
	}

	private LevelAwarePatternLayout createLayout(boolean showLevel)
	{
		LevelAwarePatternLayout layout = new LevelAwarePatternLayout(registry);
		layout.setContext(context);
		layout.setPattern(ConsoleLogPatternFactory.create(showLevel, false));
		layout.start();
		return layout;
	}

	private LevelAwarePatternLayout createLayout(ConsoleLogKeywordFilter filter)
	{
		LevelAwarePatternLayout layout = new LevelAwarePatternLayout(registry, filter);
		layout.setContext(context);
		layout.setPattern(ConsoleLogPatternFactory.create(false, false));
		layout.start();
		return layout;
	}

	private LoggingEvent event(Level level, String message, Throwable throwable)
	{
		Logger logger = context.getLogger("example.Script");
		return new LoggingEvent(
			LevelAwarePatternLayoutTest.class.getName(),
			logger,
			level,
			message,
			throwable,
			null);
	}
}
