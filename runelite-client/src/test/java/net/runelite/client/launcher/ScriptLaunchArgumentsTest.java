package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ScriptLaunchArgumentsTest
{
	@Test
	public void removesSeparatedScriptArgumentFromForwardedArguments()
	{
		ScriptLaunchArguments arguments = ScriptLaunchArguments.parse(
			new String[]{"--safe-mode", "--script", "My Script", "--debug"});

		assertTrue(arguments.hasScript());
		assertEquals("My Script", arguments.getScript());
		assertArrayEquals(
			new String[]{"--safe-mode", "--debug"},
			arguments.getForwardedArguments());
	}

	@Test
	public void acceptsEqualsSyntaxWithoutChangingCase()
	{
		assertEquals(
			"InternalScript",
			ScriptLaunchArguments.parse(
				new String[]{"--script=InternalScript"}).getScript());
	}

	@Test
	public void preservesArgumentsWhenScriptIsAbsent()
	{
		String[] original = {"--safe-mode"};
		ScriptLaunchArguments arguments = ScriptLaunchArguments.parse(original);

		assertFalse(arguments.hasScript());
		assertArrayEquals(original, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsMissingEmptyAndDuplicateValues()
	{
		assertRejected(
			new String[]{"--script"},
			"--script requires a value.");
		assertRejected(
			new String[]{"--script="},
			"--script must not be empty.");
		assertRejected(
			new String[]{"--script", "   "},
			"--script must not be empty.");
		assertRejected(
			new String[]{"--script", "One", "--script=Two"},
			"--script may only be specified once.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			ScriptLaunchArguments.parse(arguments);
			fail("Expected the script argument to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
