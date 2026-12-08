package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JagexLaunchArgumentsTest
{
	@Test
	public void removesSensitiveArgumentsFromForwardedArguments()
	{
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{
			"--safe-mode",
			"--session-id", "secret-session",
			"--character-id=42",
			"--display-name", "Example Character",
			"--debug"
		});

		assertTrue(arguments.hasCredentials());
		assertEquals("secret-session", arguments.getSessionId());
		assertEquals("42", arguments.getCharacterId());
		assertEquals("Example Character", arguments.getDisplayName());
		assertArrayEquals(
			new String[]{"--safe-mode", "--debug"},
			arguments.getForwardedArguments());
		assertFalse(arguments.toString().contains("secret-session"));
		assertFalse(arguments.toString().contains("Example Character"));
	}

	@Test
	public void acceptsMissingDisplayName()
	{
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{
			"--session-id=session",
			"--character-id", "42"
		});

		assertTrue(arguments.hasCredentials());
		assertNull(arguments.getDisplayName());
	}

	@Test
	public void preservesOriginalArrayWhenNoJagexArgumentsArePresent()
	{
		String[] original = {"--safe-mode"};
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(original);

		assertFalse(arguments.hasCredentials());
		assertArrayEquals(original, arguments.getForwardedArguments());
		assertSame(original[0], arguments.getForwardedArguments()[0]);
	}

	@Test
	public void returnsDefensiveCopyOfForwardedArguments()
	{
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{"--safe-mode"});
		String[] forwarded = arguments.getForwardedArguments();
		forwarded[0] = "changed";

		assertArrayEquals(new String[]{"--safe-mode"}, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsMissingRequiredArgument()
	{
		assertRejected(
			new String[]{"--session-id", "session"},
			"--character-id is required when using Jagex Account arguments.");
	}

	@Test
	public void rejectsDisplayNameWithoutCredentials()
	{
		assertRejected(
			new String[]{"--display-name", "Example Character"},
			"--session-id is required when using Jagex Account arguments.");
	}

	@Test
	public void rejectsDuplicateArgument()
	{
		assertRejected(
			new String[]{
				"--session-id", "first",
				"--session-id", "second",
				"--character-id", "42"
			},
			"--session-id may only be specified once.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			JagexLaunchArguments.parse(arguments);
			fail("Expected the Jagex Account arguments to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
