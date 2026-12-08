package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FpsLaunchArgumentsTest
{
	@Test
	public void removesSeparatedFpsArgumentFromForwardedArguments()
	{
		FpsLaunchArguments arguments = FpsLaunchArguments.parse(new String[]{
			"--safe-mode",
			"--fps", "10",
			"--debug"
		});

		assertTrue(arguments.hasFps());
		assertEquals(10, arguments.getFps());
		assertArrayEquals(new String[]{"--safe-mode", "--debug"}, arguments.getForwardedArguments());
	}

	@Test
	public void acceptsEqualsSyntaxAndRangeBoundaries()
	{
		assertEquals(1, FpsLaunchArguments.parse(new String[]{"--fps=1"}).getFps());
		assertEquals(360, FpsLaunchArguments.parse(new String[]{"--fps=360"}).getFps());
	}

	@Test
	public void preservesArgumentsWhenFpsIsAbsent()
	{
		FpsLaunchArguments arguments = FpsLaunchArguments.parse(new String[]{"--safe-mode"});

		assertFalse(arguments.hasFps());
		assertArrayEquals(new String[]{"--safe-mode"}, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsInvalidFpsValues()
	{
		assertRejected(new String[]{"--fps", "0"}, "--fps must be an integer from 1 to 360.");
		assertRejected(new String[]{"--fps", "361"}, "--fps must be an integer from 1 to 360.");
		assertRejected(new String[]{"--fps", "fast"}, "--fps must be an integer from 1 to 360.");
	}

	@Test
	public void rejectsDuplicateFpsArguments()
	{
		assertRejected(
			new String[]{"--fps", "10", "--fps=20"},
			"--fps may only be specified once.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			FpsLaunchArguments.parse(arguments);
			fail("Expected the FPS argument to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
