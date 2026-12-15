package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.AppenderBase;
import javax.swing.SwingUtilities;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
	public void resetAndFormatUpdatesRetainTheSameLiveKeywordFilter()
	{
		ConsoleLogKeywordFilter filter = new ConsoleLogKeywordFilter();
		filter.update(true, "filtered payload", false);
		controller = new ConsoleLogFormatController(clientUi, colorRegistry, filter);
		controller.start(false, false);
		LoggingEvent hidden = new LoggingEvent(getClass().getName(), context.getLogger("fixture.Script"),
			Level.WARN, "{} payload", null, new Object[]{"filtered"});
		clientUi.consoleLogAppender.doAppend(hidden);
		assertEquals("", clientUi.consoleLogAppender.output.toString());
		assertEquals(0, colorRegistry.pendingCount());

		clientUi.consoleLogAppender.replaceLayout(ORIGINAL_PATTERN);
		controller.refresh();
		clientUi.consoleLogAppender.doAppend(hidden);
		controller.update(true, true);
		clientUi.consoleLogAppender.doAppend(hidden);
		assertEquals("A reset must not silently bypass the filter", "", clientUi.consoleLogAppender.output.toString());
		assertEquals(0, colorRegistry.pendingCount());

		filter.update(false, "filtered payload", false);
		clientUi.consoleLogAppender.doAppend(hidden);
		assertTrue(clientUi.consoleLogAppender.output.toString().contains("WARN"));
		assertTrue(clientUi.consoleLogAppender.output.toString().contains("filtered payload"));
		assertEquals(1, colorRegistry.pendingCount());

		clientUi.consoleLogAppender.output.setLength(0);
		filter.update(true, "filtered payload", false);
		controller.stop();
		clientUi.consoleLogAppender.doAppend(hidden);
		assertFalse("Stopping customization restores the original unfiltered layout",
			clientUi.consoleLogAppender.output.toString().isEmpty());
		assertEquals("The plain restored layout must not register extra metadata", 1, colorRegistry.pendingCount());
	}

	@Test
	public void loggerResetReinstallsTheTrackedLayoutWithoutPolling() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start(false, false);
			context.reset();
			// The original appender also recreates its layout during reset.
			clientUi.consoleLogAppender.replaceLayout(ORIGINAL_PATTERN);
		});
		SwingUtilities.invokeAndWait(() -> { });
		assertTrue(clientUi.consoleLogAppender.layout() instanceof LevelAwarePatternLayout);
		assertEquals(ConsoleLogPatternFactory.create(false, false), clientUi.consoleLogAppender.pattern());
	}

	@Test
	public void queuedResetDoesNotReinstallAfterStopOrRestart() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start(false, false);
			context.reset();
			controller.stop();
		});
		SwingUtilities.invokeAndWait(() -> { });
		assertEquals(PatternLayout.class, clientUi.consoleLogAppender.layout().getClass());
		assertEquals(ORIGINAL_PATTERN, clientUi.consoleLogAppender.pattern());
		assertTrue(context.getCopyOfListenerList().isEmpty());

		SwingUtilities.invokeAndWait(() -> controller.start(true, true));
		assertEquals(1, context.getCopyOfListenerList().size());
		SwingUtilities.invokeAndWait(() ->
		{
			context.reset();
			clientUi.consoleLogAppender.replaceLayout(ORIGINAL_PATTERN);
		});
		SwingUtilities.invokeAndWait(() -> { });
		assertEquals(ConsoleLogPatternFactory.create(true, true), clientUi.consoleLogAppender.pattern());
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
		private final StringBuilder output = new StringBuilder();

		private FakeAppender(LoggerContext context, String pattern)
		{
			setContext(context);
			replaceLayout(pattern);
			start();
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
			output.append(layout.doLayout(eventObject));
		}
	}
}
