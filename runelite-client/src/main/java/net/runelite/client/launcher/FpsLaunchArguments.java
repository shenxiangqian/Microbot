package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;

/** FPS Control arguments consumed by the Microbot launcher. */
public final class FpsLaunchArguments
{
	private static final String FPS = "--fps";
	private static final int MIN_FPS = 1;
	private static final int MAX_FPS = 360;

	private final Integer fps;
	private final String[] forwardedArguments;

	private FpsLaunchArguments(Integer fps, String[] forwardedArguments)
	{
		this.fps = fps;
		this.forwardedArguments = forwardedArguments;
	}

	public static FpsLaunchArguments parse(String[] arguments)
	{
		Integer fps = null;
		List<String> forwarded = new ArrayList<>();

		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			if (!isFpsOption(argument))
			{
				forwarded.add(argument);
				continue;
			}

			if (fps != null)
			{
				throw new IllegalArgumentException(FPS + " may only be specified once.");
			}

			String value;
			int equalsIndex = argument.indexOf('=');
			if (equalsIndex >= 0)
			{
				value = argument.substring(equalsIndex + 1);
			}
			else
			{
				if (i + 1 >= arguments.length || isFpsOption(arguments[i + 1]))
				{
					throw new IllegalArgumentException(FPS + " requires a value.");
				}
				value = arguments[++i];
			}

			fps = parseFps(value);
		}

		if (fps == null)
		{
			return new FpsLaunchArguments(null, arguments);
		}

		return new FpsLaunchArguments(fps, forwarded.toArray(new String[0]));
	}

	public boolean hasFps()
	{
		return fps != null;
	}

	public int getFps()
	{
		if (fps == null)
		{
			throw new IllegalStateException("No FPS value was provided.");
		}
		return fps;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	private static boolean isFpsOption(String argument)
	{
		return argument.equals(FPS) || argument.startsWith(FPS + "=");
	}

	private static int parseFps(String value)
	{
		try
		{
			int parsed = Integer.parseInt(value.trim());
			if (parsed < MIN_FPS || parsed > MAX_FPS)
			{
				throw new NumberFormatException();
			}
			return parsed;
		}
		catch (NumberFormatException ex)
		{
			throw new IllegalArgumentException(FPS + " must be an integer from 1 to 360.");
		}
	}
}
