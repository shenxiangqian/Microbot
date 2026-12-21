package com.dsbot.accounts;

import java.nio.file.Path;
import java.util.Map;
import java.util.WeakHashMap;

/** Public, versioned handshake with the application's own launcher. Never accepts credentials. */
public final class AgentBridge
{
	private static final String TARGET = "net.runelite.client.RuneLite";
	private static final Map<ClassLoader, Boolean> TRANSFORMED = new WeakHashMap<>();
	private static boolean installed;
	private static AccountStoragePlan plan;

	private AgentBridge()
	{
	}

	public static int protocolVersion()
	{
		return 1;
	}

	/** No files are created here: the original cache migration must run first. */
	public static synchronized void configure(String absoluteRoot, String characterId, boolean cleanRandomDat)
	{
		if (!installed)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_MISSING: Start with the accounts agent using -javaagent.");
		}
		if (absoluteRoot == null || absoluteRoot.isBlank() || characterId == null || characterId.isEmpty())
		{
			throw new IllegalArgumentException("ACCOUNTS_INVALID_PLAN: An absolute accounts root and numeric character ID are required.");
		}
		Path root = Path.of(absoluteRoot);
		if (!root.isAbsolute())
		{
			throw new IllegalArgumentException("ACCOUNTS_INVALID_PLAN: The accounts root must be absolute.");
		}
		for (int index = 0; index < characterId.length(); index++)
		{
			char digit = characterId.charAt(index);
			if (digit < '0' || digit > '9')
			{
				throw new IllegalArgumentException("ACCOUNTS_INVALID_PLAN: The character ID must contain ASCII digits only.");
			}
		}
		root = root.normalize();
		if (plan != null)
		{
			if (plan.accountsRoot.equals(root) && plan.characterId.equals(characterId)
				&& plan.cleanRandomDat == cleanRandomDat)
			{
				return;
			}
			throw new IllegalStateException("ACCOUNTS_ALREADY_CONFIGURED: Restart the client to select another storage identity.");
		}
		plan = new AccountStoragePlan(root, characterId, cleanRandomDat);
	}

	/** A transformer exception alone does not prevent the VM from loading the original class. */
	public static synchronized void requireReady(Class<?> target)
	{
		if (!installed)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_MISSING: Start with the accounts agent using -javaagent.");
		}
		if (plan == null)
		{
			throw new IllegalStateException("ACCOUNTS_NOT_CONFIGURED: Configure account storage before starting the client.");
		}
		if (target == null || !TARGET.equals(target.getName())
			|| target.getClassLoader() != AgentBridge.class.getClassLoader()
			|| !Boolean.TRUE.equals(TRANSFORMED.get(target.getClassLoader())))
		{
			throw new IllegalStateException("ACCOUNTS_TRANSFORM_MISMATCH: Account isolation could not be enabled; use a matching client and accounts agent. Startup was stopped.");
		}
	}

	static synchronized void installed()
	{
		if (installed)
		{
			throw new IllegalStateException("ACCOUNTS_AGENT_DUPLICATE: Attach the accounts agent only once.");
		}
		installed = true;
	}

	static synchronized void transformed(ClassLoader loader, boolean applied)
	{
		TRANSFORMED.put(loader, applied);
	}

	static synchronized AccountStoragePlan plan()
	{
		return plan;
	}
}
