package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;

/** Sound suppression arguments consumed by the Microbot launcher. */
public final class DisableSoundsLaunchArguments
{
	private static final String DISABLE_SOUNDS = "--disable-sounds";

	private final boolean disableSounds;
	private final String[] forwardedArguments;

	private DisableSoundsLaunchArguments(boolean disableSounds, String[] forwardedArguments)
	{
		this.disableSounds = disableSounds;
		this.forwardedArguments = forwardedArguments;
	}

	public static DisableSoundsLaunchArguments parse(String[] arguments)
	{
		boolean disableSounds = false;
		List<String> forwarded = new ArrayList<>();

		for (String argument : arguments)
		{
			if (argument.equals(DISABLE_SOUNDS))
			{
				if (disableSounds)
				{
					throw new IllegalArgumentException(DISABLE_SOUNDS + " may only be specified once.");
				}
				disableSounds = true;
				continue;
			}

			if (argument.startsWith(DISABLE_SOUNDS + "="))
			{
				throw new IllegalArgumentException(DISABLE_SOUNDS + " does not accept a value.");
			}

			forwarded.add(argument);
		}

		if (!disableSounds)
		{
			return new DisableSoundsLaunchArguments(false, arguments);
		}

		return new DisableSoundsLaunchArguments(true, forwarded.toArray(new String[0]));
	}

	public boolean isDisableSounds()
	{
		return disableSounds;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}
}
