package net.runelite.client.launcher;

import java.lang.reflect.InvocationTargetException;

/** Optional public Agent handshake; the ordinary client has no runtime dependency on the Agent. */
public final class AccountsRootLaunchControl
{
	private AccountsRootLaunchControl()
	{
	}

	public static void prepare(AccountsRootLaunchArguments arguments, JagexLaunchArguments credentials)
	{
		prepare(arguments, credentials, AccountsRootLaunchControl.class.getClassLoader(),
			"com.dsbot.accounts.AgentBridge", "net.runelite.client.RuneLite");
	}

	static void prepare(AccountsRootLaunchArguments arguments, JagexLaunchArguments credentials,
		ClassLoader applicationLoader, String bridgeName, String targetName)
	{
		if (!arguments.isEnabled() || arguments.isHelp())
		{
			return;
		}
		if (!credentials.hasCredentials())
		{
			throw new IllegalArgumentException("--accounts-root requires --session-id and --character-id.");
		}
		String characterId = credentials.getCharacterId();
		if (!characterId.matches("[0-9]+"))
		{
			throw new IllegalArgumentException("--character-id must contain ASCII digits when --accounts-root is used.");
		}
		Class<?> bridge;
		try
		{
			bridge = Class.forName(bridgeName, true, applicationLoader);
		}
		catch (ClassNotFoundException failure)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_MISSING: add -javaagent:<accounts-agent.jar> before -jar.");
		}
		catch (LinkageError failure)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_INCOMPATIBLE: the accounts Agent could not be loaded.");
		}
		try
		{
			if (bridge.getClassLoader() != applicationLoader
				|| !Integer.valueOf(1).equals(bridge.getMethod("protocolVersion").invoke(null)))
			{
				throw new IllegalStateException("ACCOUNTS_AGENT_INCOMPATIBLE: use the matching accounts Agent and application loader.");
			}
			bridge.getMethod("configure", String.class, String.class, boolean.class)
				.invoke(null, arguments.getRoot().toString(), characterId, arguments.isCleanRandomDat());
			// Transformer exceptions alone do not stop the JVM from using the original class.
			// Force class definition, without static initialization, then check the actual loader's result.
			Class<?> target = Class.forName(targetName, false, applicationLoader);
			bridge.getMethod("requireReady", Class.class).invoke(null, target);
		}
		catch (InvocationTargetException failure)
		{
			Throwable cause = failure.getCause();
			if (cause instanceof IllegalArgumentException)
			{
				throw (IllegalArgumentException) cause;
			}
			if (cause instanceof IllegalStateException)
			{
				throw (IllegalStateException) cause;
			}
			throw new IllegalStateException("ACCOUNTS_AGENT_FAILED: account isolation could not be enabled.");
		}
		catch (ReflectiveOperationException | LinkageError failure)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_INCOMPATIBLE: account isolation could not be verified; startup stopped.");
		}
	}
}
