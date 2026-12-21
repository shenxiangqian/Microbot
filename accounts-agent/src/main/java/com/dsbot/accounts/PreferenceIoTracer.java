package com.dsbot.accounts;

import java.nio.file.Path;

/** Optional diagnostics. Disabled tracing never initializes the JFR implementation. */
public final class PreferenceIoTracer
{
	private static Session active;

	private PreferenceIoTracer()
	{
	}

	public static synchronized void start(Path accountHome, Path sharedHome)
	{
		if (!Boolean.getBoolean("accounts.preferences.trace") || active != null)
		{
			return;
		}
		try
		{
			active = JfrPreferenceIoTracer.open(accountHome, sharedHome);
			ClientWarningLog.warn("ACCOUNTS_PREFERENCES_TRACE_ENABLED: Preference I/O diagnostics enabled; paths in the client log panel are redacted.");
		}
		catch (Exception | LinkageError failure)
		{
			// Do not include a path-bearing exception message or stack trace.
			ClientWarningLog.warn("ACCOUNTS_PREFERENCES_TRACE_UNAVAILABLE: Diagnostics could not start ("
				+ failure.getClass().getSimpleName() + "); account storage remains enabled.");
		}
	}

	static synchronized void flushNow()
	{
		if (active != null)
		{
			active.flushNow();
		}
	}

	static synchronized void close()
	{
		if (active != null)
		{
			active.close();
			active = null;
		}
		ClientWarningLog.flushPending();
	}

	interface Session
	{
		void flushNow();

		void close();
	}
}
