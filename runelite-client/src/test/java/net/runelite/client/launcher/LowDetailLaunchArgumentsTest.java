package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class LowDetailLaunchArgumentsTest
{
	@Test
	public void removesLowDetailFlagFromForwardedArguments()
	{
		LowDetailLaunchArguments arguments = LowDetailLaunchArguments.parse(new String[]{
			"--safe-mode",
			"--low-detail",
			"--debug"
		});

		assertTrue(arguments.isLowDetail());
		assertArrayEquals(new String[]{"--safe-mode", "--debug"}, arguments.getForwardedArguments());
	}

	@Test
	public void preservesArgumentsWhenLowDetailIsAbsent()
	{
		LowDetailLaunchArguments arguments = LowDetailLaunchArguments.parse(new String[]{"--safe-mode"});

		assertFalse(arguments.isLowDetail());
		assertArrayEquals(new String[]{"--safe-mode"}, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsDuplicateFlag()
	{
		assertRejected(
			new String[]{"--low-detail", "--low-detail"},
			"--low-detail may only be specified once.");
	}

	@Test
	public void rejectsFlagValue()
	{
		assertRejected(
			new String[]{"--low-detail=true"},
			"--low-detail does not accept a value.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			LowDetailLaunchArguments.parse(arguments);
			fail("Expected the Low Detail argument to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
