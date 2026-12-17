package net.runelite.client.launcher;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CpuLimitLaunchArgumentsTest
{
	private static final String[] VALUE_OPTIONS = {
		"jav_config", "profile", "character", "proxy", "sessionfile",
		"index", "fps", "session-id", "character-id", "display-name", "script",
		"proxy-type", "proxy-host", "proxy-port", "proxy-user", "proxy-pass"
	};

	@Test
	public void removesOnlyTheCpuLimitFromCombinedLaunchArguments()
	{
		String[] original = {"--index", "12", "--proxy-type", "socks5",
			"--proxy-host", "localhost", "--proxy-port=1234", "--proxy-user", "user",
			"--proxy-pass", "password", "--session-id", "session", "--character-id", "character",
			"--display-name", "name", "--fps", "10", "--cpu-limit", "20",
			"--script", "Script name", "--low-detail", "--disable-sounds", "--safe-mode"};
		CpuLimitLaunchArguments parsed = CpuLimitLaunchArguments.parse(original);

		assertTrue(parsed.hasCpuLimit());
		assertEquals(20, parsed.getCpuLimit());
		assertArrayEquals(new String[]{"--index", "12", "--proxy-type", "socks5",
			"--proxy-host", "localhost", "--proxy-port=1234", "--proxy-user", "user",
			"--proxy-pass", "password", "--session-id", "session", "--character-id", "character",
			"--display-name", "name", "--fps", "10", "--script", "Script name",
			"--low-detail", "--disable-sounds", "--safe-mode"}, parsed.getForwardedArguments());
	}

	@Test
	public void acceptsEqualsAndRangeBoundaries()
	{
		assertEquals(1, CpuLimitLaunchArguments.parse(new String[]{"--cpu-limit=1"}).getCpuLimit());
		assertEquals(100, CpuLimitLaunchArguments.parse(new String[]{"--cpu-limit", "100"}).getCpuLimit());
		assertEquals(20, CpuLimitLaunchArguments.parse(new String[]{"--cpu-limit= 20 "}).getCpuLimit());
	}

	@Test
	public void doesNotEnableALimitWhenTheOptionIsAbsent()
	{
		String[] original = {"--safe-mode", "--debug"};
		CpuLimitLaunchArguments parsed = CpuLimitLaunchArguments.parse(original);
		assertFalse(parsed.hasCpuLimit());
		assertArrayEquals(original, parsed.getForwardedArguments());
		try
		{
			parsed.getCpuLimit();
			fail("An absent CPU limit must not have a numeric default.");
		}
		catch (IllegalStateException ex)
		{
			assertEquals("No CPU limit value was provided.", ex.getMessage());
		}
	}

	@Test
	public void preservesRequiredOptionValuesForBothHyphenForms()
	{
		for (String option : VALUE_OPTIONS)
		{
			for (String prefix : new String[]{"-", "--"})
			{
				for (String value : new String[]{"--cpu-limit", "--cpu-limit=99", "--"})
				{
					String[] forwarded = {prefix + option, value, "--debug"};
					CpuLimitLaunchArguments absent = CpuLimitLaunchArguments.parse(forwarded);
					assertFalse(option, absent.hasCpuLimit());
					assertArrayEquals(forwarded, absent.getForwardedArguments());
					CpuLimitLaunchArguments present = CpuLimitLaunchArguments.parse(new String[]{
						prefix + option, value, "--cpu-limit=20", "--debug"});
					assertEquals(option, 20, present.getCpuLimit());
					assertArrayEquals(forwarded, present.getForwardedArguments());
				}
			}
		}
	}

	@Test
	public void leavesInlineValuesOpaqueAndDoesNotConsumeTheFollowingOption()
	{
		for (String option : VALUE_OPTIONS)
		{
			String inline = "--" + option + "=--cpu-limit";
			CpuLimitLaunchArguments parsed = CpuLimitLaunchArguments.parse(
				new String[]{inline, "--cpu-limit=20"});
			assertEquals(20, parsed.getCpuLimit());
			assertArrayEquals(new String[]{inline}, parsed.getForwardedArguments());
		}
	}

	@Test
	public void respectsTheEndOfOptionsMarker()
	{
		String[] afterMarker = {"--", "--cpu-limit", "99", "--cpu-limit=30"};
		CpuLimitLaunchArguments absent = CpuLimitLaunchArguments.parse(afterMarker);
		assertFalse(absent.hasCpuLimit());
		assertArrayEquals(afterMarker, absent.getForwardedArguments());
		CpuLimitLaunchArguments present = CpuLimitLaunchArguments.parse(
			new String[]{"--cpu-limit=20", "--", "--cpu-limit", "99", "--cpu-limit=30"});
		assertEquals(20, present.getCpuLimit());
		assertArrayEquals(afterMarker, present.getForwardedArguments());
	}

	@Test
	public void preservesUnknownOptionsAndUnrelatedIncompleteOptions()
	{
		String[] original = {"--cpu-limit-extra=10", "positional", "--profile"};
		CpuLimitLaunchArguments parsed = CpuLimitLaunchArguments.parse(original);
		assertFalse(parsed.hasCpuLimit());
		assertArrayEquals(original, parsed.getForwardedArguments());
	}

	@Test
	public void rejectsMissingEmptyInvalidAndOutOfRangeValuesWithoutEchoingThem()
	{
		assertRejected(new String[]{"--cpu-limit"}, "--cpu-limit requires a value.");
		assertRejected(new String[]{"--cpu-limit", "--", "20"}, "--cpu-limit requires a value.");
		assertRejected(new String[]{"--cpu-limit", "--cpu-limit=20"}, "--cpu-limit requires a value.");
		for (String value : new String[]{"", " ", "\t", "0", "101", "-1", "20.0",
			"20%", "2147483648", "credential-that-must-not-appear"})
		{
			assertRejected(new String[]{"--cpu-limit", value},
				"--cpu-limit must be an integer from 1 to 100.");
			assertRejected(new String[]{"--cpu-limit=" + value},
				"--cpu-limit must be an integer from 1 to 100.");
		}
	}

	@Test
	public void rejectsRepeatedLimitsAcrossBothSyntaxes()
	{
		assertRejected(new String[]{"--cpu-limit", "20", "--cpu-limit=30"},
			"--cpu-limit may only be specified once.");
		assertRejected(new String[]{"--cpu-limit=20", "--cpu-limit", "30"},
			"--cpu-limit may only be specified once.");
	}

	@Test
	public void doesNotRetainOrExposeMutableArgumentArrays()
	{
		for (String[] input : new String[][]{{"--debug"}, {"--cpu-limit=20", "--debug"}})
		{
			CpuLimitLaunchArguments parsed = CpuLimitLaunchArguments.parse(input);
			input[input.length - 1] = "changed-input";
			String[] exposed = parsed.getForwardedArguments();
			exposed[0] = "changed-output";
			assertArrayEquals(new String[]{"--debug"}, parsed.getForwardedArguments());
		}
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			CpuLimitLaunchArguments.parse(arguments);
			fail("Expected the CPU limit option to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
			assertNull("The cause must not expose an unredacted numeric parse error.", ex.getCause());
		}
	}
}
