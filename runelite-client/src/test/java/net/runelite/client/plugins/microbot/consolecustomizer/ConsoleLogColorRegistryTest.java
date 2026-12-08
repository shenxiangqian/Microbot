package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import org.junit.Before;
import org.junit.Test;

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
