package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ConsoleLogKeywordFilterTest
{
	private LoggerContext context;
	private ConsoleLogKeywordFilter filter;

	@Before
	public void setUp()
	{
		context = new LoggerContext();
		filter = new ConsoleLogKeywordFilter();
	}

	@After
	public void tearDown()
	{
		context.stop();
	}

	@Test
	public void startsDisabledAndUsesDefaultKeywordsWhenUnset()
	{
		LoggingEvent event = event(Level.INFO, "[WebWalk] calculating route", null);
		assertFalse(filter.shouldHide(event));
		for (String keywords : new String[]{null, "", "  \n\t\r\n  "})
		{
			filter.update(true, keywords, false);
			assertTrue(filter.shouldHide(event));
			assertTrue(filter.shouldHide(event(Level.INFO, "[Walker] walking to destination", null)));
			assertTrue(filter.shouldHide(event(Level.WARN, "Failed to load exit portal config", null)));
			assertFalse(filter.shouldHide(event(Level.WARN, "transport timeout", null)));
		}
		filter.update(false, "", false);
		assertFalse(filter.shouldHide(event));
	}

	@Test
	public void matchesTheFormattedMessageAfterArgumentSubstitution()
	{
		filter.update(true, "blue widget 42", false);
		LoggingEvent formatted = event(Level.INFO, "Result for {} {}", null, "blue widget", 42);
		assertTrue(filter.shouldHide(formatted));
		assertFalse(filter.shouldHide(event(Level.INFO, "Result for {} {}", null, "green widget", 42)));
	}

	@Test
	public void treatsTrimmedNonemptyLinesAsAlternativeKeywords()
	{
		filter.update(true, "\n  transport timeout  \r\n\t\r\n retry exhausted \n", false);

		assertTrue(filter.shouldHide(event(Level.INFO, "TRANSPORT TIMEOUT while connecting", null)));
		assertTrue(filter.shouldHide(event(Level.ERROR, "The retry exhausted marker occurred", null)));
		assertFalse(filter.shouldHide(event(Level.WARN, "transport retry completed", null)));
		assertFalse(filter.shouldHide(event(Level.INFO, "[WebWalk] calculating route", null)));
	}

	@Test
	public void specialCharactersAreLiteralRatherThanRegularExpressions()
	{
		filter.update(true, ".*\n[a-z]\nC:\\jobs\\(draft)?", false);

		assertFalse(filter.shouldHide(event(Level.INFO, "arbitrary text abc", null)));
		assertTrue(filter.shouldHide(event(Level.INFO, "literal .* token", null)));
		assertTrue(filter.shouldHide(event(Level.INFO, "literal [a-z] token", null)));
		assertTrue(filter.shouldHide(event(Level.INFO, "C:\\jobs\\(draft)? was skipped", null)));
	}

	@Test
	public void keywordAndCaseChangesTakeEffectWithoutRecreatingTheFilter()
	{
		LoggingEvent upper = event(Level.INFO, "Warning: first action", null);
		LoggingEvent lower = event(Level.INFO, "warning: second action", null);
		filter.update(true, "Warning", true);
		assertTrue(filter.shouldHide(upper));
		assertFalse(filter.shouldHide(lower));

		filter.update(true, "Warning", false);
		assertTrue(filter.shouldHide(lower));
		filter.update(true, "second action", false);
		assertFalse(filter.shouldHide(upper));
		assertTrue(filter.shouldHide(lower));
		filter.update(false, "second action", false);
		assertFalse(filter.shouldHide(lower));
	}

	@Test
	public void doesNotMatchTheEventLevelLoggerNameOrTimestamp()
	{
		LoggingEvent event = event(Level.ERROR, "operation completed", null);
		event.setTimeStamp(0);
		filter.update(true, "ERROR\nexample.Script\n00:00:00\n1970", false);

		assertFalse(filter.shouldHide(event));
		assertTrue(filter.shouldHide(event(Level.INFO, "The body includes ERROR literally", null)));
	}

	@Test
	public void matchesExceptionTypesFramesCausesAndSuppressedFailures()
	{
		IllegalArgumentException cause = new IllegalArgumentException("root-cause-marker");
		cause.setStackTrace(new StackTraceElement[]{
			new StackTraceElement("fixture.CauseReader", "read", "CauseReader.java", 17)
		});
		IllegalStateException suppressed = new IllegalStateException("suppressed-marker");
		suppressed.setStackTrace(new StackTraceElement[]{
			new StackTraceElement("fixture.CleanupWorker", "close", "CleanupWorker.java", 23)
		});
		RuntimeException failure = new RuntimeException("outer-marker", cause);
		failure.setStackTrace(new StackTraceElement[]{
			new StackTraceElement("fixture.TaskWorker", "execute", "TaskWorker.java", 31)
		});
		failure.addSuppressed(suppressed);
		LoggingEvent event = event(Level.ERROR, "operation failed", failure);
		String[] keywords = {
			"outer-marker", "root-cause-marker", "suppressed-marker", "IllegalArgumentException",
			"CauseReader.java:17", "CleanupWorker.java:23", "TaskWorker.execute", "Caused by:", "Suppressed:"
		};

		for (String keyword : keywords)
		{
			filter.update(true, keyword, true);
			assertTrue("Missing throwable content: " + keyword, filter.shouldHide(event));
		}
		filter.update(true, "a different failure", false);
		assertFalse(filter.shouldHide(event));
	}

	private LoggingEvent event(Level level, String template, Throwable throwable, Object... arguments)
	{
		Logger logger = context.getLogger("example.Script");
		return new LoggingEvent(getClass().getName(), logger, level, template, throwable, arguments);
	}
}
