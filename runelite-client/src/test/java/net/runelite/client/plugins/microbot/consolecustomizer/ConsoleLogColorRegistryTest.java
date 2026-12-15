package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class ConsoleLogColorRegistryTest
{
	private ConsoleLogColorRegistry registry;

	@Before
	public void setUp()
	{
		registry = new ConsoleLogColorRegistry();
	}

	@Test
	public void mapsFormattedLogWithoutColoringPlainStdout()
	{
		registry.record("warn message\n", Level.WARN);
		registry.insert(0, "plain output\nwarn message\n");

		assertNull(levelAt(0));
		assertSame(Level.WARN, levelAt("plain output\n".length()));
	}

	@Test
	public void colorsEntireErrorStackAsOneEvent()
	{
		String error = "error message\n"
			+ "java.lang.IllegalStateException: boom\n"
			+ "\tat example.Script.run(Script.java:12)\n";
		registry.record(error, Level.ERROR);
		registry.insert(0, error);

		assertSame(Level.ERROR, levelAt(0));
		assertSame(Level.ERROR, levelAt(error.indexOf("java.lang")));
		assertSame(Level.ERROR, levelAt(error.indexOf("\tat ")));
	}

	@Test
	public void matchesEventsThatReachDocumentOutOfRegistrationOrder()
	{
		registry.record("first\n", Level.INFO);
		registry.record("second\n", Level.ERROR);
		registry.insert(0, "second\nfirst\n");

		assertSame(Level.ERROR, levelAt(0));
		assertSame(Level.INFO, levelAt("second\n".length()));
	}

	@Test
	public void recoversWhenConsoleDiscardsMoreThanSixteenBufferedEvents()
	{
		for (int i = 0; i < 128; i++)
		{
			registry.record("discarded event " + i + "\n", Level.DEBUG);
		}
		String warning = "retained warning\n";
		registry.record(warning, Level.WARN);
		registry.insert(0, warning);

		assertSame(Level.WARN, levelAt(0));
		int offset = warning.length();
		for (int i = 0; i < 20; i++)
		{
			String error = "new error " + i + "\n";
			registry.record(error, Level.ERROR);
			registry.insert(offset, error);
			assertSame(Level.ERROR, levelAt(offset));
			offset += error.length();
		}
		assertEquals("Discarded metadata must eventually expire", 0, registry.pendingCount());
	}

	@Test
	public void croppedEventPrefixDoesNotPreventFollowingCompleteEventsFromMatching()
	{
		for (int i = 0; i < 32; i++)
		{
			registry.record("dropped before stack " + i + "\n", Level.INFO);
		}
		String error = "error header\njava.lang.IllegalStateException: sample\n"
			+ "\tat example.Script.run(Script.java:12)\n";
		String croppedTail = error.substring(error.indexOf("StateException"));
		String warning = "following complete warning\n";
		String stdout = "plain console output\n";
		registry.record(error, Level.ERROR);
		registry.record(warning, Level.WARN);
		registry.insert(0, croppedTail + warning + stdout);

		assertNull("A partial event is insufficient to distinguish stdout", levelAt(0));
		assertNull(levelAt(croppedTail.length() - 1));
		assertSame(Level.WARN, levelAt(croppedTail.length()));
		assertSame(Level.WARN, levelAt(croppedTail.length() + warning.length() - 1));
		assertNull(levelAt(croppedTail.length() + warning.length()));

		int nextOffset = croppedTail.length() + warning.length() + stdout.length();
		String next = "new complete error\n";
		registry.record(next, Level.ERROR);
		registry.insert(nextOffset, next);
		assertSame(Level.ERROR, levelAt(nextOffset));
	}

	@Test
	public void pendingOverflowDoesNotLeaveRecentEventsBehindUnmatchableMetadata()
	{
		for (int i = 0; i < 5000; i++)
		{
			registry.record("queued event " + i + "\n", Level.INFO);
		}
		assertEquals(4096, registry.pendingCount());
		String error = "recent error after queue overflow\n";
		registry.record(error, Level.ERROR);
		registry.insert(0, "untracked stdout\n" + error);

		assertEquals(4096, registry.pendingCount() + 1);
		assertNull(levelAt(0));
		assertSame(Level.ERROR, levelAt("untracked stdout\n".length()));

		String warning = "later warning after queue overflow\n";
		int offset = "untracked stdout\n".length() + error.length();
		registry.record(warning, Level.WARN);
		registry.insert(offset, warning);
		assertSame(Level.WARN, levelAt(offset));
	}

	@Test
	public void overflowedMetadataLeavesOldTextUncoloredWhileRetainedEventsStillMatch()
	{
		for (int i = 0; i < 4097; i++)
		{
			registry.record("overflow batch " + i + "\n", Level.WARN);
		}
		String old = "overflow batch 0\n";
		String retained = "overflow batch 1\n";
		registry.insert(0, old + retained);

		assertNull("An evicted level must not be guessed for old text", levelAt(0));
		assertSame(Level.WARN, levelAt(old.length()));
	}

	@Test
	public void recoveryStillPreservesEventsThatArriveOutOfOrder()
	{
		for (int i = 0; i < 32; i++)
		{
			registry.record("out of order " + i + "\n", i == 31 ? Level.ERROR : Level.INFO);
		}
		String last = "out of order 31\n";
		String first = "out of order 0\n";
		registry.insert(0, last + first);

		assertSame(Level.ERROR, levelAt(0));
		assertSame(Level.INFO, levelAt(last.length()));
	}

	@Test
	public void unmatchedStdoutDoesNotConsumeAnEventBeforeItsFullTextArrives()
	{
		String event = "full event header\nshared text tail\n";
		String stdout = "shared text tail\n";
		registry.record(event, Level.ERROR);
		registry.insert(0, stdout);

		assertNull(levelAt(0));
		assertEquals(1, registry.pendingCount());
		registry.insert(stdout.length(), event);
		assertNull(levelAt(0));
		assertSame(Level.ERROR, levelAt(stdout.length()));
		assertEquals(0, registry.pendingCount());
	}

	@Test
	public void adjustsRangesAfterConsoleHeadTrimAndClear()
	{
		String oldLine = "old warning\n";
		String currentLine = "current error\n";
		registry.record(oldLine, Level.WARN);
		registry.insert(0, oldLine);
		registry.record(currentLine, Level.ERROR);
		registry.insert(oldLine.length(), currentLine);

		registry.remove(0, oldLine.length());
		assertSame(Level.ERROR, levelAt(0));

		registry.remove(0, currentLine.length());
		assertNull(levelAt(0));
	}

	@Test
	public void keepsRangesCorrectWhenTextIsInsertedBeforeThem()
	{
		registry.record("error\n", Level.ERROR);
		registry.insert(0, "error\n");
		registry.insert(0, "stdout\n");

		assertNull(levelAt(0));
		assertSame(Level.ERROR, levelAt("stdout\n".length()));
	}

	private Level levelAt(int offset)
	{
		return registry.segmentAt(offset, offset + 1).getLevel();
	}
}
