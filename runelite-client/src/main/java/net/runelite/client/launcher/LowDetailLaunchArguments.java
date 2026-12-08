package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;

/** Low Detail arguments consumed by the Microbot launcher. */
public final class LowDetailLaunchArguments
{
	private static final String LOW_DETAIL = "--low-detail";

	private final boolean lowDetail;
	private final String[] forwardedArguments;

	private LowDetailLaunchArguments(boolean lowDetail, String[] forwardedArguments)
	{
		this.lowDetail = lowDetail;
		this.forwardedArguments = forwardedArguments;
	}

	public static LowDetailLaunchArguments parse(String[] arguments)
	{
		boolean lowDetail = false;
		List<String> forwarded = new ArrayList<>();

		for (String argument : arguments)
		{
			if (argument.equals(LOW_DETAIL))
			{
				if (lowDetail)
				{
					throw new IllegalArgumentException(LOW_DETAIL + " may only be specified once.");
				}
				lowDetail = true;
				continue;
			}

			if (argument.startsWith(LOW_DETAIL + "="))
			{
				throw new IllegalArgumentException(LOW_DETAIL + " does not accept a value.");
			}

			forwarded.add(argument);
		}

		if (!lowDetail)
		{
			return new LowDetailLaunchArguments(false, arguments);
		}

		return new LowDetailLaunchArguments(true, forwarded.toArray(new String[0]));
	}

	public boolean isLowDetail()
	{
		return lowDetail;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}
}
