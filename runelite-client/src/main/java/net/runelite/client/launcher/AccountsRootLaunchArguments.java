package net.runelite.client.launcher;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Consumes account storage options before any launcher or upstream argument parser. */
public final class AccountsRootLaunchArguments
{
	// Preserve values even when they look like one of our switches.
	private static final Set<String> VALUE_OPTIONS = Set.of(
		"cpu-limit", "index", "fps", "session-id", "character-id", "display-name", "script",
		"jav_config", "profile", "character", "proxy", "sessionfile",
		"proxy-type", "proxy-host", "proxy-port", "proxy-user", "proxy-pass");

	private final Path root;
	private final boolean cleanRandomDat;
	private final boolean help;
	private final String[] forwardedArguments;

	private AccountsRootLaunchArguments(Path root, boolean cleanRandomDat, boolean help, String[] forwarded)
	{
		this.root = root;
		this.cleanRandomDat = cleanRandomDat;
		this.help = help;
		this.forwardedArguments = forwarded;
	}

	public static AccountsRootLaunchArguments parse(String[] arguments)
	{
		Path root = null;
		boolean help = false;
		List<String> forwarded = new ArrayList<>();
		Set<Integer> cleanIndexes = new HashSet<>();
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
			int equals = argument.indexOf('=');
			String option = optionName(equals < 0 ? argument : argument.substring(0, equals));
			if ("accounts-root".equals(option))
			{
				if (root != null)
				{
					throw new IllegalArgumentException("--accounts-root may only be specified once.");
				}
				String value;
				if (equals >= 0)
				{
					value = argument.substring(equals + 1);
				}
				else
				{
					if (++i >= arguments.length || arguments[i].startsWith("-"))
					{
						throw new IllegalArgumentException("--accounts-root requires a directory value.");
					}
					value = arguments[i];
				}
				if (value.isBlank())
				{
					throw new IllegalArgumentException("--accounts-root must not be empty.");
				}
				try
				{
					root = Paths.get(value).toAbsolutePath().normalize();
				}
				catch (InvalidPathException failure)
				{
					throw new IllegalArgumentException("--accounts-root is not a valid directory path.");
				}
				continue;
			}
			if (equals < 0 && "clean-randomdat".equals(option))
			{
				cleanIndexes.add(forwarded.size());
			}
			help |= equals < 0 && "help".equals(option);
			forwarded.add(argument);
			if (equals < 0 && VALUE_OPTIONS.contains(option) && i + 1 < arguments.length)
			{
				forwarded.add(arguments[++i]);
			}
		}
		List<String> filtered = new ArrayList<>();
		for (int i = 0; i < forwarded.size(); i++)
		{
			if (root == null || !cleanIndexes.contains(i))
			{
				filtered.add(forwarded.get(i));
			}
		}
		return new AccountsRootLaunchArguments(root, root != null && !cleanIndexes.isEmpty(),
			help, filtered.toArray(new String[0]));
	}

	public boolean isEnabled()
	{
		return root != null;
	}

	public Path getRoot()
	{
		return root;
	}

	public boolean isCleanRandomDat()
	{
		return cleanRandomDat;
	}

	public boolean isHelp()
	{
		return help;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	private static String optionName(String argument)
	{
		return argument.startsWith("--") ? argument.substring(2)
			: argument.startsWith("-") ? argument.substring(1) : "";
	}
}
