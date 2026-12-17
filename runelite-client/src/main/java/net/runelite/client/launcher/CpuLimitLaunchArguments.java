package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Process CPU limit consumed before the launcher's other argument parsers. */
public final class CpuLimitLaunchArguments
{
	private static final String CPU_LIMIT = "--cpu-limit";
	private static final Set<String> VALUE_OPTIONS = Set.of(
		"jav_config", "profile", "character", "proxy", "sessionfile",
		"index", "fps", "session-id", "character-id", "display-name", "script",
		"proxy-type", "proxy-host", "proxy-port", "proxy-user", "proxy-pass");

	private final Integer cpuLimit;
	private final String[] forwardedArguments;

	private CpuLimitLaunchArguments(Integer cpuLimit, String[] forwardedArguments)
	{
		this.cpuLimit = cpuLimit;
		this.forwardedArguments = forwardedArguments.clone();
	}

	public static CpuLimitLaunchArguments parse(String[] arguments)
	{
		Integer cpuLimit = null;
		List<String> forwarded = new ArrayList<>();
		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			if ("--".equals(argument))
			{
				for (; i < arguments.length; i++)
				{
					forwarded.add(arguments[i]);
				}
				break;
			}
			if (isValueOption(argument))
			{
				// Required values remain opaque, even when they look like options
				// or the end-of-options marker. The owning parser validates them.
				forwarded.add(argument);
				if (i + 1 < arguments.length)
				{
					forwarded.add(arguments[++i]);
				}
				continue;
			}
			if (!isCpuLimitOption(argument))
			{
				forwarded.add(argument);
				continue;
			}
			if (cpuLimit != null)
			{
				throw new IllegalArgumentException(CPU_LIMIT + " may only be specified once.");
			}
			String value;
			int equals = argument.indexOf('=');
			if (equals >= 0)
			{
				value = argument.substring(equals + 1);
			}
			else
			{
				if (i + 1 >= arguments.length || "--".equals(arguments[i + 1])
					|| isCpuLimitOption(arguments[i + 1]))
				{
					throw new IllegalArgumentException(CPU_LIMIT + " requires a value.");
				}
				value = arguments[++i];
			}
			cpuLimit = parseCpuLimit(value);
		}
		return new CpuLimitLaunchArguments(cpuLimit, forwarded.toArray(new String[0]));
	}

	public boolean hasCpuLimit()
	{
		return cpuLimit != null;
	}

	public int getCpuLimit()
	{
		if (cpuLimit == null)
		{
			throw new IllegalStateException("No CPU limit value was provided.");
		}
		return cpuLimit;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	private static boolean isCpuLimitOption(String argument)
	{
		return CPU_LIMIT.equals(argument) || argument != null && argument.startsWith(CPU_LIMIT + "=");
	}

	private static boolean isValueOption(String argument)
	{
		if (argument == null || !argument.startsWith("-") || argument.indexOf('=') >= 0)
		{
			return false;
		}
		return VALUE_OPTIONS.contains(argument.substring(argument.startsWith("--") ? 2 : 1));
	}

	private static int parseCpuLimit(String value)
	{
		try
		{
			if (value == null)
			{
				throw new NumberFormatException();
			}
			int parsed = Integer.parseInt(value.trim());
			if (parsed < 1 || parsed > 100)
			{
				throw new NumberFormatException();
			}
			return parsed;
		}
		catch (NumberFormatException ex)
		{
			// Do not include the value or NumberFormatException: it may be a
			// credential belonging to another launch option supplied by mistake.
			throw new IllegalArgumentException(CPU_LIMIT + " must be an integer from 1 to 100.");
		}
	}
}
