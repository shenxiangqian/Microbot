package net.runelite.client.launcher;

import java.util.concurrent.atomic.AtomicReference;

/** Carries one external-script request from the launcher to the toolbar plugin. */
public final class ScriptLaunchControl
{
	private static final AtomicReference<String> REQUESTED_SCRIPT =
		new AtomicReference<>();

	private ScriptLaunchControl()
	{
	}

	public static void apply(ScriptLaunchArguments arguments)
	{
		REQUESTED_SCRIPT.set(
			arguments.hasScript() ? arguments.getScript() : null);
	}

	public static String consumeRequestedScript()
	{
		return REQUESTED_SCRIPT.getAndSet(null);
	}
}
