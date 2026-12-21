package net.runelite.client.launcher;

import java.nio.file.Paths;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AccountsRootLaunchArgumentsTest
{
	@Test
	public void consumesRootAndDefersRandomDatCleaning()
	{
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(new String[]{
			"--clean-randomdat", "--accounts-root", "accounts directory", "--debug", "--session-id=value"});
		assertEquals(Paths.get("accounts directory").toAbsolutePath().normalize(), result.getRoot());
		assertTrue(result.isEnabled());
		assertTrue(result.isCleanRandomDat());
		assertArrayEquals(new String[]{"--debug", "--session-id=value"}, result.getForwardedArguments());
	}

	@Test
	public void acceptsEqualsAndLegacySyntax()
	{
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(new String[]{
			"-accounts-root=accounts", "-clean-randomdat"});
		assertTrue(result.isEnabled());
		assertTrue(result.isCleanRandomDat());
		assertEquals(0, result.getForwardedArguments().length);
	}

	@Test
	public void leavesCleaningUnchangedWithoutAccountIsolation()
	{
		String[] input = {"--clean-randomdat", "--debug"};
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(input);
		assertFalse(result.isEnabled());
		assertFalse(result.isCleanRandomDat());
		assertArrayEquals(input, result.getForwardedArguments());
	}

	@Test
	public void respectsSeparatorAndDoesNotCleanPositionalSwitches()
	{
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(new String[]{
			"--accounts-root=accounts", "--", "--clean-randomdat", "--accounts-root", "literal", "--help"});
		assertFalse(result.isCleanRandomDat());
		assertFalse(result.isHelp());
		assertArrayEquals(new String[]{"--", "--clean-randomdat", "--accounts-root", "literal", "--help"},
			result.getForwardedArguments());
	}

	@Test
	public void protectsRequiredValuesFromOurOptionRecognition()
	{
		String[] input = {"--profile", "--accounts-root", "--character", "--clean-randomdat",
			"--session-id", "--help", "--proxy-pass", "--accounts-root"};
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(input);
		assertFalse(result.isEnabled());
		assertFalse(result.isHelp());
		assertArrayEquals(input, result.getForwardedArguments());
	}

	@Test
	public void recognizesHelpWithoutTurningAnOptionValueIntoHelp()
	{
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(new String[]{
			"--accounts-root=accounts", "--profile=--help", "--help"});
		assertTrue(result.isHelp());
	}

	@Test
	public void returnsDefensiveCopy()
	{
		AccountsRootLaunchArguments result = AccountsRootLaunchArguments.parse(new String[]{"--debug"});
		result.getForwardedArguments()[0] = "changed";
		assertArrayEquals(new String[]{"--debug"}, result.getForwardedArguments());
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsDuplicateRoot()
	{
		AccountsRootLaunchArguments.parse(new String[]{"--accounts-root=first", "--accounts-root=second"});
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsMissingValue()
	{
		AccountsRootLaunchArguments.parse(new String[]{"--accounts-root"});
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsSwitchInPlaceOfValue()
	{
		AccountsRootLaunchArguments.parse(new String[]{"--accounts-root", "--debug"});
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsEmptyValue()
	{
		AccountsRootLaunchArguments.parse(new String[]{"--accounts-root= "});
	}
}
