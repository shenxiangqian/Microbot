package com.dsbot.accounts;

import java.lang.instrument.Instrumentation;

/** Startup-only agent; never eagerly loads or initializes an application class. */
public final class AccountsAgent
{
	private AccountsAgent()
	{
	}

	public static void premain(String arguments, Instrumentation instrumentation)
	{
		if (arguments != null && !arguments.isEmpty())
		{
			throw new IllegalArgumentException("ACCOUNTS_AGENT_ARGUMENTS: Pass account options to the client launcher, not the agent.");
		}
		// Constructing the transformer first loads its private ASM dependencies before registration.
		RuneLiteStartTransformer transformer = new RuneLiteStartTransformer();
		instrumentation.addTransformer(transformer, false);
		AgentBridge.installed();
	}
}
