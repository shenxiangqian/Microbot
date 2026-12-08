package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Jagex Account arguments consumed by the Microbot launcher.
 *
 * <p>The session id is deliberately excluded from {@link #toString()} and from validation
 * messages. The consumed arguments are not forwarded to RuneLite, which logs its arguments at
 * startup.</p>
 */
public final class JagexLaunchArguments
{
	private static final String SESSION_ID = "--session-id";
	private static final String CHARACTER_ID = "--character-id";
	private static final String DISPLAY_NAME = "--display-name";
	private static final List<String> OPTIONS = List.of(SESSION_ID, CHARACTER_ID, DISPLAY_NAME);

	private final String sessionId;
	private final String characterId;
	private final String displayName;
	private final String[] forwardedArguments;

	private JagexLaunchArguments(
		String sessionId,
		String characterId,
		String displayName,
		String[] forwardedArguments)
	{
		this.sessionId = sessionId;
		this.characterId = characterId;
		this.displayName = displayName;
		this.forwardedArguments = forwardedArguments;
	}

	public static JagexLaunchArguments parse(String[] arguments)
	{
		Map<String, String> values = new LinkedHashMap<>();
		List<String> forwarded = new ArrayList<>();

		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			String option = option(argument);
			if (option == null)
			{
				forwarded.add(argument);
				continue;
			}

			String value;
			int equalsIndex = argument.indexOf('=');
			if (equalsIndex >= 0)
			{
				value = argument.substring(equalsIndex + 1);
			}
			else
			{
				if (i + 1 >= arguments.length || option(arguments[i + 1]) != null)
				{
					throw new IllegalArgumentException(option + " requires a value.");
				}
				value = arguments[++i];
			}

			if (values.putIfAbsent(option, value) != null)
			{
				throw new IllegalArgumentException(option + " may only be specified once.");
			}
		}

		if (values.isEmpty())
		{
			return new JagexLaunchArguments(null, null, null, arguments);
		}

		String sessionId = required(values, SESSION_ID).trim();
		String characterId = required(values, CHARACTER_ID).trim();
		String displayName = values.get(DISPLAY_NAME);
		if (displayName != null)
		{
			displayName = displayName.trim();
			if (displayName.isEmpty())
			{
				throw new IllegalArgumentException(DISPLAY_NAME + " must not be empty.");
			}
		}

		return new JagexLaunchArguments(
			sessionId,
			characterId,
			displayName,
			forwarded.toArray(new String[0]));
	}

	public boolean hasCredentials()
	{
		return sessionId != null;
	}

	public String getSessionId()
	{
		return sessionId;
	}

	public String getCharacterId()
	{
		return characterId;
	}

	public String getDisplayName()
	{
		return displayName;
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	@Override
	public String toString()
	{
		return "JagexLaunchArguments{credentials=" + hasCredentials()
			+ ", displayNameProvided=" + (displayName != null) + '}';
	}

	private static String option(String argument)
	{
		for (String option : OPTIONS)
		{
			if (argument.equals(option) || argument.startsWith(option + "="))
			{
				return option;
			}
		}
		return null;
	}

	private static String required(Map<String, String> values, String option)
	{
		String value = values.get(option);
		if (value == null)
		{
			throw new IllegalArgumentException(option + " is required when using Jagex Account arguments.");
		}
		if (value.isBlank())
		{
			throw new IllegalArgumentException(option + " must not be empty.");
		}
		return value;
	}
}
