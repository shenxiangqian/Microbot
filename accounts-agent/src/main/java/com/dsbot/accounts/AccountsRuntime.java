package com.dsbot.accounts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** Invoked at the original property assignment, after cache migration and before initialization. */
public final class AccountsRuntime
{
	private AccountsRuntime()
	{
	}

	public static String setJagexUserHome(String key, String originalHome)
	{
		AccountStoragePlan plan = AgentBridge.plan();
		if (plan == null)
		{
			return System.setProperty(key, originalHome);
		}
		if (!"jagex.userhome".equals(key))
		{
			throw new IllegalStateException("ACCOUNTS_HOOK_MISMATCH: Unexpected account storage hook.");
		}
		try
		{
			Path accountHome = JagexAccountStorage.prepare(Path.of(originalHome), plan.accountsRoot,
				plan.characterId, plan.cleanRandomDat);
			PreferenceIoTracer.start(accountHome, Path.of(originalHome));
			return System.setProperty(key, accountHome.toString());
		}
		catch (IOException failure)
		{
			// Storage exposes sanitized codes/messages and strips path-bearing file-system causes.
			throw new UncheckedIOException("ACCOUNTS_STORAGE_FAILED: Unable to prepare isolated files; verify same-volume hard-link support, permissions and cache files.",
				failure);
		}
	}
}
