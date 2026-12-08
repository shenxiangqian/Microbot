package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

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
