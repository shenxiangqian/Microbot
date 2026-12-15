package net.runelite.client.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;

/** Applies the local-client startup policy without changing the upstream startup sequence. */
@Slf4j
public final class StartupPolicyLaunchControl implements AutoCloseable
{
	private static final AtomicInteger ACTIVE_STARTUPS = new AtomicInteger();
	// Preserve required argument values before recognizing policy switches. Keep in sync with the bootstrap parser.
	private static final Set<String> FORWARDED_VALUE_OPTIONS = Set.of("jav_config", "profile", "character", "proxy");

	private final Path sessionDirectory;
	private final Path sessionFile;
	private final String[] forwardedArguments;
	private boolean keepSession;
	private boolean closed;

	private StartupPolicyLaunchControl(Path sessionDirectory, List<String> arguments)
	{
		this.sessionDirectory = sessionDirectory;
		sessionFile = sessionDirectory.resolve("session");
		// DeleteOnExit runs in reverse registration order; the session must go before its directory.
		sessionDirectory.toFile().deleteOnExit();
		sessionFile.toFile().deleteOnExit();

		// Prefix the policy so a required option value equal to "--" is never mistaken for a separator.
		arguments.add(0, "--sessionfile=" + sessionFile.toAbsolutePath());
		arguments.add(0, "--noupdate");
		forwardedArguments = arguments.toArray(new String[0]);
		ACTIVE_STARTUPS.incrementAndGet();
	}

	public static StartupPolicyLaunchControl prepare(String[] arguments) throws IOException
	{
		return prepare(arguments, null);
	}

	static StartupPolicyLaunchControl prepare(String[] arguments, Path temporaryRoot) throws IOException
	{
		List<String> forwarded = normalizeArguments(arguments);
		Path directory = temporaryRoot == null
			? Files.createTempDirectory("microbot-startup-session-")
			: Files.createTempDirectory(temporaryRoot, "microbot-startup-session-");
		try
		{
			return new StartupPolicyLaunchControl(directory, forwarded);
		}
		catch (RuntimeException failure)
		{
			try
			{
				Files.deleteIfExists(directory);
			}
			catch (IOException cleanupFailure)
			{
				failure.addSuppressed(cleanupFailure);
			}
			throw failure;
		}
	}

	public String[] getForwardedArguments()
	{
		return forwardedArguments.clone();
	}

	public static boolean shouldSkipOnlineInitialization()
	{
		return ACTIVE_STARTUPS.get() > 0;
	}

	/** The injected session manager may use this directory for a later manual RuneLite login. */
	public void keepSessionUntilExit()
	{
		if (closed)
		{
			throw new IllegalStateException("The startup policy has already finished.");
		}
		keepSession = true;
	}

	@Override
	public void close()
	{
		if (closed)
		{
			return;
		}
		closed = true;
		ACTIVE_STARTUPS.decrementAndGet();
		if (!keepSession)
		{
			try
			{
				// Only remove the two paths owned by this launch, never a user-supplied session or directory tree.
				Files.deleteIfExists(sessionFile);
				Files.deleteIfExists(sessionDirectory);
			}
			catch (IOException failure)
			{
				log.debug("Temporary RuneLite session cleanup deferred until exit ({})", failure.getClass().getSimpleName());
			}
		}
	}

	private static List<String> normalizeArguments(String[] arguments)
	{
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

			int equals = argument.indexOf('=');
			String option = optionName(equals < 0 ? argument : argument.substring(0, equals));
			if (FORWARDED_VALUE_OPTIONS.contains(option))
			{
				forwarded.add(argument);
				if (equals < 0)
				{
					if (++i >= arguments.length)
					{
						throw new IllegalArgumentException("--" + option + " requires a value.");
					}
					forwarded.add(arguments[i]);
				}
			}
			else if ("sessionfile".equals(option))
			{
				String value;
				if (equals >= 0)
				{
					value = argument.substring(equals + 1);
				}
				else
				{
					if (++i >= arguments.length)
					{
						throw new IllegalArgumentException("--sessionfile requires a value.");
					}
					value = arguments[i];
				}
				if (value.isEmpty() || "--".equals(value))
				{
					throw new IllegalArgumentException("--sessionfile requires a nonempty value.");
				}
			}
			else if ("noupdate".equals(option))
			{
				if (equals >= 0)
				{
					throw new IllegalArgumentException("--noupdate does not accept a value.");
				}
			}
			else
			{
				forwarded.add(argument);
			}
		}
		return forwarded;
	}

	private static String optionName(String argument)
	{
		if (argument.startsWith("--"))
		{
			return argument.substring(2);
		}
		return argument.startsWith("-") ? argument.substring(1) : "";
	}
}
