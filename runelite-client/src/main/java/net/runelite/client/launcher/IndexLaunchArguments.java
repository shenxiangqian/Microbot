package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;

/** Window title arguments consumed by the Microbot launcher. */
public final class IndexLaunchArguments
{
	private static final String INDEX = "--index";

	private final String index;
	private final String[] forwardedArguments;

	private IndexLaunchArguments(String index, String[] forwardedArguments)
	{
		this.index = index;
		this.forwardedArguments = forwardedArguments;
	}

	public static IndexLaunchArguments parse(String[] arguments)
	{
		String index = null;
		List<String> forwarded = new ArrayList<>();

		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			if (!isIndexOption(argument))
			{
				forwarded.add(argument);
				continue;
			}

			if (index != null)
			{
				throw new IllegalArgumentException(INDEX + " may only be specified once.");
			}

			String value;
			int equalsIndex = argument.indexOf('=');
			if (equalsIndex >= 0)
			{
				value = argument.substring(equalsIndex + 1);
			}
			else
			{
				if (i + 1 >= arguments.length || isIndexOption(arguments[i + 1]))
				{
					throw new IllegalArgumentException(INDEX + " requires a value.");
				}
				value = arguments[++i];
			}

			if (value.trim().isEmpty())
			{
				throw new IllegalArgumentException(INDEX + " must not be empty.");
			}
			index = value;
		}

		if (index == null)
		{
			return new IndexLaunchArguments(null, arguments);
		}

		return new IndexLaunchArguments(index, forwarded.toArray(new String[0]));
	}

	public boolean hasIndex()
	{
		return index != null;
	}

	public String getIndex()
	{
		if (index == null)
		{
			throw new IllegalStateException("No index value was provided.");
		}
		return index;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	private static boolean isIndexOption(String argument)
	{
		return argument.equals(INDEX) || argument.startsWith(INDEX + "=");
	}
}
