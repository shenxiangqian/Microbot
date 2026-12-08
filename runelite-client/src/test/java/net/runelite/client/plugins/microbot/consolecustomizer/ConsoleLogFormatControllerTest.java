package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ConsoleLogFormatControllerTest
{
	private static final String ORIGINAL_PATTERN =
		"%d{HH:mm:ss} %-5level %logger{36} - %msg%n";

	private LoggerContext context;
	private FakeClientUi clientUi;
	private ConsoleLogColorRegistry colorRegistry;
	private ConsoleLogFormatController controller;

	@Before
	public void setUp()
	{
		context = new LoggerContext();
		clientUi = new FakeClientUi(context, ORIGINAL_PATTERN);
		colorRegistry = new ConsoleLogColorRegistry();
		controller = new ConsoleLogFormatController(clientUi, colorRegistry);
	}

	@After
	public void tearDown()
	{
		controller.stop();
		context.stop();
	}

	@Test
	public void appliesReappliesAndRestoresPattern()
	{
		String compactPattern = ConsoleLogPatternFactory.create(false, false);
		controller.start(false, false);
		assertEquals(compactPattern, clientUi.consoleLogAppender.pattern());
		assertEquals(
			LevelAwarePatternLayout.class,
			clientUi.consoleLogAppender.layout().getClass());

		clientUi.consoleLogAppender.replaceLayout(compactPattern);
		controller.refresh();
		assertEquals(compactPattern, clientUi.consoleLogAppender.pattern());
		assertEquals(
			LevelAwarePatternLayout.class,
			clientUi.consoleLogAppender.layout().getClass());

		controller.stop();
		assertEquals(ORIGINAL_PATTERN, clientUi.consoleLogAppender.pattern());
	}

	private static final class FakeClientUi
	{
		private final FakeAppender consoleLogAppender;

		private FakeClientUi(LoggerContext context, String pattern)
		{
			consoleLogAppender = new FakeAppender(context, pattern);
		}
	}

	private static final class FakeAppender extends AppenderBase<ILoggingEvent>
	{
		private PatternLayout layout;

		private FakeAppender(LoggerContext context, String pattern)
		{
			setContext(context);
			replaceLayout(pattern);
		}

		private void replaceLayout(String pattern)
		{
			layout = new PatternLayout();
			layout.setContext(getContext());
			layout.setPattern(pattern);
			layout.start();
		}

		private String pattern()
		{
			return layout.getPattern();
		}

		private PatternLayout layout()
		{
			return layout;
		}

		@Override
		protected void append(ILoggingEvent eventObject)
		{
		}
	}
}
