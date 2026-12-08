package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ConsoleLogPatternFactoryTest
{
	private LoggerContext context;

	@Before
	public void setUp()
	{
		context = new LoggerContext();
	}

	@After
	public void tearDown()
	{
		context.stop();
	}

	@Test
	public void defaultShowsOnlyTimeAndMessage()
	{
		String line = format(false, false);

		assertTrue(line.matches("\\d{2}:\\d{2}:\\d{2} restored input\\R"));
		assertFalse(line.contains("INFO"));
		assertFalse(line.contains("ToolbarButtonsPlugin"));
	}

	@Test
	public void levelAndLoggerCanBeEnabledIndependently()
	{
		String levelOnly = format(true, false);
		assertTrue(levelOnly.contains("INFO"));
		assertFalse(levelOnly.contains("ToolbarButtonsPlugin"));

		String loggerOnly = format(false, true);
		assertFalse(loggerOnly.contains("INFO"));
		assertTrue(loggerOnly.contains("ToolbarButtonsPlugin - restored input"));
	}

	@Test
	public void bothOptionalFieldsCanBeEnabled()
	{
		String line = format(true, true);

		assertTrue(line.contains("INFO"));
		assertTrue(line.contains("ToolbarButtonsPlugin - restored input"));
	}

	@Test
	public void throwableDetailsRemainVisible()
	{
		String line = format(false, false, new IllegalStateException("boom"));

		assertTrue(line.contains("IllegalStateException: boom"));
	}

	private String format(boolean showLevel, boolean showLogger)
	{
		return format(showLevel, showLogger, null);
	}

	private String format(boolean showLevel, boolean showLogger, Throwable throwable)
	{
		PatternLayout layout = new PatternLayout();
		layout.setContext(context);
		layout.setPattern(ConsoleLogPatternFactory.create(showLevel, showLogger));
		layout.start();

		Logger logger = context.getLogger(
			"net.runelite.client.plugins.microbot.toolbar.ToolbarButtonsPlugin");
		LoggingEvent event = new LoggingEvent(
			ConsoleLogPatternFactoryTest.class.getName(),
			logger,
			Level.INFO,
			"restored input",
			throwable,
			null);
		return layout.doLayout(event);
	}
}
