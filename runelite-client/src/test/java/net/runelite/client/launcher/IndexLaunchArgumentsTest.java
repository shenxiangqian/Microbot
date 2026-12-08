package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class IndexLaunchArgumentsTest
{
	@Test
	public void removesSeparatedIndexArgumentFromForwardedArguments()
	{
		IndexLaunchArguments arguments = IndexLaunchArguments.parse(new String[]{
			"--safe-mode",
			"--index", "Account 1",
			"--debug"
		});

		assertTrue(arguments.hasIndex());
		assertEquals("Account 1", arguments.getIndex());
		assertArrayEquals(new String[]{"--safe-mode", "--debug"}, arguments.getForwardedArguments());
	}

	@Test
	public void acceptsEqualsSyntaxWithoutTrimmingTheTitle()
	{
		assertEquals(" Account 1 ",
			IndexLaunchArguments.parse(new String[]{"--index= Account 1 "}).getIndex());
	}

	@Test
	public void preservesArgumentsWhenIndexIsAbsent()
	{
		String[] original = {"--safe-mode"};
		IndexLaunchArguments arguments = IndexLaunchArguments.parse(original);

		assertFalse(arguments.hasIndex());
		assertArrayEquals(original, arguments.getForwardedArguments());
	}

	@Test
	public void rejectsMissingEmptyAndDuplicateValues()
	{
		assertRejected(new String[]{"--index"}, "--index requires a value.");
		assertRejected(new String[]{"--index="}, "--index must not be empty.");
		assertRejected(new String[]{"--index", "   "}, "--index must not be empty.");
		assertRejected(
			new String[]{"--index", "12", "--index=13"},
			"--index may only be specified once.");
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			IndexLaunchArguments.parse(arguments);
			fail("Expected the index argument to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
