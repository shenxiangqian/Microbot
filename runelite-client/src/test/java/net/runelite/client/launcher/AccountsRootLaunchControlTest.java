package net.runelite.client.launcher;

import java.nio.file.Paths;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AccountsRootLaunchControlTest
{
	@Test
	public void disabledAndHelpDoNotNeedAnAgent()
	{
		AccountsRootLaunchControl.prepare(AccountsRootLaunchArguments.parse(new String[0]), emptyCredentials());
		AccountsRootLaunchControl.prepare(AccountsRootLaunchArguments.parse(new String[]{
			"--accounts-root=accounts", "--help"}), emptyCredentials());
	}

	@Test
	public void enabledIsolationRejectsMissingAgent()
	{
		assertFailure("ACCOUNTS_AGENT_MISSING", () -> AccountsRootLaunchControl.prepare(plan(), credentials()));
	}

	@Test
	public void rejectsMissingCredentialsBeforeLoadingAgent()
	{
		try
		{
			AccountsRootLaunchControl.prepare(plan(), emptyCredentials());
			fail("Expected missing credentials to be rejected");
		}
		catch (IllegalArgumentException expected)
		{
			assertTrue(expected.getMessage().contains("--character-id"));
		}
	}

	@Test
	public void passesOnlyStoragePlanAndLoadsTargetWithoutInitializingIt()
	{
		GoodBridge.ready = false;
		AccountsRootLaunchControl.prepare(plan(), credentials(), getClass().getClassLoader(),
			GoodBridge.class.getName(), Target.class.getName());
		assertEquals(Paths.get("accounts").toAbsolutePath().normalize().toString(), GoodBridge.root);
		assertEquals("123", GoodBridge.character);
		assertTrue(GoodBridge.clean);
		assertTrue(GoodBridge.ready);
		assertFalse(TargetState.initialized);
	}

	@Test
	public void rejectsIncompatibleProtocol()
	{
		assertFailure("ACCOUNTS_AGENT_INCOMPATIBLE", () -> AccountsRootLaunchControl.prepare(plan(), credentials(),
			getClass().getClassLoader(), WrongVersionBridge.class.getName(), Target.class.getName()));
	}

	@Test
	public void propagatesExplicitReadinessFailure()
	{
		assertFailure("ACCOUNTS_TRANSFORM_MISMATCH", () -> AccountsRootLaunchControl.prepare(plan(), credentials(),
			getClass().getClassLoader(), UnreadyBridge.class.getName(), Target.class.getName()));
	}

	private static AccountsRootLaunchArguments plan()
	{
		return AccountsRootLaunchArguments.parse(new String[]{"--accounts-root=accounts", "--clean-randomdat"});
	}

	private static JagexLaunchArguments credentials()
	{
		return JagexLaunchArguments.parse(new String[]{"--session-id=not-passed-to-agent", "--character-id=123"});
	}

	private static JagexLaunchArguments emptyCredentials()
	{
		return JagexLaunchArguments.parse(new String[0]);
	}

	private static void assertFailure(String code, Runnable action)
	{
		try
		{
			action.run();
			fail("Expected startup to be stopped");
		}
		catch (IllegalStateException expected)
		{
			assertTrue(expected.getMessage(), expected.getMessage().contains(code));
			assertFalse(expected.getMessage().contains("not-passed-to-agent"));
		}
	}

	public static class GoodBridge
	{
		static String root;
		static String character;
		static boolean clean;
		static boolean ready;

		public static int protocolVersion()
		{
			return 1;
		}

		public static void configure(String directory, String id, boolean cleanRandomDat)
		{
			root = directory;
			character = id;
			clean = cleanRandomDat;
		}

		public static void requireReady(Class<?> target)
		{
			assertEquals(Target.class.getName(), target.getName());
			ready = true;
		}
	}

	public static class WrongVersionBridge extends GoodBridge
	{
		public static int protocolVersion()
		{
			return 2;
		}
	}

	public static class UnreadyBridge extends GoodBridge
	{
		public static void requireReady(Class<?> target)
		{
			throw new IllegalStateException("ACCOUNTS_TRANSFORM_MISMATCH: startup stopped.");
		}
	}

	public static class TargetState
	{
		static boolean initialized;
	}

	public static class Target
	{
		static
		{
			TargetState.initialized = true;
		}
	}
}
