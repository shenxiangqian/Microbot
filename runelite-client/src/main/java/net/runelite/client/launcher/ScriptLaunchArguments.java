package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;

/** External script arguments consumed by the Microbot launcher. */
public final class ScriptLaunchArguments
{
	private static final String SCRIPT = "--script";

	private final String script;
	private final String[] forwardedArguments;

	private ScriptLaunchArguments(String script, String[] forwardedArguments)
	{
		this.script = script;
		this.forwardedArguments = forwardedArguments;
	}

	public static ScriptLaunchArguments parse(String[] arguments)
	{
		String script = null;
		List<String> forwarded = new ArrayList<>();

		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			if (!isScriptOption(argument))
			{
				forwarded.add(argument);
				continue;
			}

			if (script != null)
			{
				throw new IllegalArgumentException(
					SCRIPT + " may only be specified once.");
			}

			String value;
			int equalsIndex = argument.indexOf('=');
			if (equalsIndex >= 0)
			{
				value = argument.substring(equalsIndex + 1);
			}
			else
			{
				if (i + 1 >= arguments.length
					|| isScriptOption(arguments[i + 1]))
				{
					throw new IllegalArgumentException(
						SCRIPT + " requires a value.");
				}
				value = arguments[++i];
			}

			if (value.trim().isEmpty())
			{
				throw new IllegalArgumentException(
					SCRIPT + " must not be empty.");
			}
			script = value;
		}

		if (script == null)
		{
			return new ScriptLaunchArguments(null, arguments);
		}
		return new ScriptLaunchArguments(
			script,
			forwarded.toArray(new String[0]));
	}

	public boolean hasScript()
	{
		return script != null;
	}

	public String getScript()
	{
		if (script == null)
		{
			throw new IllegalStateException(
				"No script value was provided.");
		}
		return script;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	private static boolean isScriptOption(String argument)
	{
		return argument.equals(SCRIPT)
			|| argument.startsWith(SCRIPT + "=");
	}
}
