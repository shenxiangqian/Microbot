package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DisableSoundsLaunchArgumentsTest
{
	@Test
	public void removesDisableSoundsFlagFromForwardedArguments()
	{
		DisableSoundsLaunchArguments arguments = DisableSoundsLaunchArguments.parse(new String[]{
			"--safe-mode",
			"--disable-sounds",
			"--debug"
		});

		assertTrue(arguments.isDisableSounds());
		assertArrayEquals(new String[]{"--safe-mode", "--debug"}, arguments.getForwardedArguments());
	}

	@Test
	public void preservesArgumentsWhenDisableSoundsIsAbsent()
	{
		DisableSoundsLaunchArguments arguments = DisableSoundsLaunchArguments.parse(new String[]{"--safe-mode"});

		assertFalse(arguments.isDisableSounds());
		assertArrayEquals(new String[]{"--safe-mode"}, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsDuplicateFlag()
	{
		assertRejected(
			new String[]{"--disable-sounds", "--disable-sounds"},
			"--disable-sounds may only be specified once.");
	}

	@Test
	public void rejectsFlagValue()
	{
		assertRejected(
			new String[]{"--disable-sounds=true"},
			"--disable-sounds does not accept a value.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			DisableSoundsLaunchArguments.parse(arguments);
			fail("Expected the disable sounds argument to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
