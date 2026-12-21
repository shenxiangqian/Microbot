package net.runelite.client;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.runelite.client.launcher.AccountsRootLaunchArguments;
import net.runelite.client.launcher.AccountsRootLaunchControl;
import net.runelite.client.launcher.CpuLimitLaunchArguments;
import net.runelite.client.launcher.CpuLimitLaunchControl;
import net.runelite.client.launcher.DeferredExternalPluginsLaunchControl;
import net.runelite.client.launcher.DisableSoundsLaunchArguments;
import net.runelite.client.launcher.DisableSoundsLaunchControl;
import net.runelite.client.launcher.DisableTrayIconLaunchControl;
import net.runelite.client.launcher.FpsLaunchArguments;
import net.runelite.client.launcher.FpsLaunchControl;
import net.runelite.client.launcher.IndexLaunchArguments;
import net.runelite.client.launcher.IndexLaunchControl;
import net.runelite.client.launcher.JagexLaunchArguments;
import net.runelite.client.launcher.JagexLaunchLogin;
import net.runelite.client.launcher.LowDetailLaunchArguments;
import net.runelite.client.launcher.LowDetailLaunchControl;
import net.runelite.client.launcher.ScriptLaunchArguments;
import net.runelite.client.launcher.ScriptLaunchControl;
import net.runelite.client.launcher.StartupPolicyLaunchControl;

/**
 * Thin application entry point for Microbot-specific launch arguments.
 *
 * <p>Custom arguments are translated to arguments already understood by RuneLite, keeping the
 * upstream entry point and proxy implementation unchanged.</p>
 */
public final class MicrobotLauncher
{
	static final String HWID_CHARACTER_ID_PROPERTY = "microbot.hwid.character-id";
	private static final String PROXY_TYPE = "--proxy-type";
	private static final String PROXY_HOST = "--proxy-host";
	private static final String PROXY_PORT = "--proxy-port";
	private static final String PROXY_USER = "--proxy-user";
	private static final String PROXY_PASS = "--proxy-pass";
	private static final List<String> PROXY_OPTIONS = List.of(
		PROXY_TYPE,
		PROXY_HOST,
		PROXY_PORT,
		PROXY_USER,
		PROXY_PASS
	);
	private static final char[] HEX = "0123456789ABCDEF".toCharArray();

	private MicrobotLauncher()
	{
	}

	public static void main(String[] args) throws Exception
	{
		AccountsRootLaunchArguments accountsArguments = AccountsRootLaunchArguments.parse(args);
		CpuLimitLaunchArguments cpuLimitArguments = CpuLimitLaunchArguments.parse(accountsArguments.getForwardedArguments());
		CpuLimitLaunchControl.apply(cpuLimitArguments);
		System.setProperty("microbot.recovery.prompt", "false");
		IndexLaunchArguments indexArguments = IndexLaunchArguments.parse(cpuLimitArguments.getForwardedArguments());
		DisableSoundsLaunchArguments disableSoundsArguments = DisableSoundsLaunchArguments.parse(
			indexArguments.getForwardedArguments());
		LowDetailLaunchArguments lowDetailArguments = LowDetailLaunchArguments.parse(disableSoundsArguments.getForwardedArguments());
		FpsLaunchArguments fpsArguments = FpsLaunchArguments.parse(lowDetailArguments.getForwardedArguments());
		JagexLaunchArguments jagexArguments = JagexLaunchArguments.parse(fpsArguments.getForwardedArguments());
		AccountsRootLaunchControl.prepare(accountsArguments, jagexArguments);
		if (accountsArguments.isHelp())
		{
			System.out.println("--accounts-root <directory>  Isolate Jagex account files; requires accounts-agent and Jagex launch credentials.");
		}
		configureHwidCharacter(jagexArguments);
		ScriptLaunchArguments scriptArguments = ScriptLaunchArguments.parse(
			jagexArguments.getForwardedArguments());
		DisableTrayIconLaunchControl.apply();
		DisableSoundsLaunchControl.apply(disableSoundsArguments.isDisableSounds());
		ScriptLaunchControl.apply(scriptArguments);
		DeferredExternalPluginsLaunchControl.prepare();
		try
		{
			boolean started;
			try (StartupPolicyLaunchControl policy = StartupPolicyLaunchControl.prepare(
				rewriteArguments(scriptArguments.getForwardedArguments())))
			{
				started = MicrobotBootstrap.start(policy.getForwardedArguments());
				if (started)
				{
					policy.keepSessionUntilExit();
				}
			}
			if (!started)
			{
				DeferredExternalPluginsLaunchControl.cancel("Client startup did not complete.");
				return;
			}
			IndexLaunchControl.apply(indexArguments);
			FpsLaunchControl.apply(fpsArguments);
			LowDetailLaunchControl.apply(lowDetailArguments);
			JagexLaunchLogin.selectCharacter(jagexArguments);
			DeferredExternalPluginsLaunchControl.apply(!scriptArguments.hasScript());
		}
		catch (Exception | LinkageError failure)
		{
			DeferredExternalPluginsLaunchControl.cancel("Client launch did not finish; external plugin startup was cancelled.");
			throw failure;
		}
	}

	static void configureHwidCharacter(JagexLaunchArguments arguments)
	{
		if (arguments.hasCredentials())
		{
			System.setProperty(
				HWID_CHARACTER_ID_PROPERTY,
				arguments.getCharacterId());
		}
	}

	static String[] rewriteArguments(String[] arguments)
	{
		Map<String, String> proxyValues = new LinkedHashMap<>();
		List<String> forwarded = new ArrayList<>();
		boolean legacyProxyPresent = false;

		for (int i = 0; i < arguments.length; i++)
		{
			String argument = arguments[i];
			String customOption = customProxyOption(argument);
			if (customOption == null)
			{
				legacyProxyPresent |= isLegacyProxyOption(argument);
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
				if (i + 1 >= arguments.length || customProxyOption(arguments[i + 1]) != null)
				{
					throw new IllegalArgumentException(customOption + " requires a value.");
				}
				value = arguments[++i];
			}

			if (proxyValues.putIfAbsent(customOption, value) != null)
			{
				throw new IllegalArgumentException(customOption + " may only be specified once.");
			}
		}

		if (proxyValues.isEmpty())
		{
			return arguments;
		}
		if (legacyProxyPresent)
		{
			throw new IllegalArgumentException(
				"Use either -proxy or the separate --proxy-* arguments, not both.");
		}

		String type = required(proxyValues, PROXY_TYPE).trim().toLowerCase(Locale.ROOT);
		if (!type.equals("socks") && !type.equals("socks5"))
		{
			throw new IllegalArgumentException("--proxy-type must be socks or socks5.");
		}

		String host = required(proxyValues, PROXY_HOST).trim();
		if (host.isEmpty())
		{
			throw new IllegalArgumentException("--proxy-host must not be empty.");
		}

		int port = parsePort(required(proxyValues, PROXY_PORT));
		boolean hasUser = proxyValues.containsKey(PROXY_USER);
		boolean hasPass = proxyValues.containsKey(PROXY_PASS);
		if (hasUser != hasPass)
		{
			throw new IllegalArgumentException("--proxy-user and --proxy-pass must be specified together.");
		}

		String user = hasUser ? proxyValues.get(PROXY_USER) : null;
		String pass = hasPass ? proxyValues.get(PROXY_PASS) : null;
		forwarded.add(buildProxyArgument(host, port, user, pass));
		return forwarded.toArray(new String[0]);
	}

	private static String customProxyOption(String argument)
	{
		for (String option : PROXY_OPTIONS)
		{
			if (argument.equals(option) || argument.startsWith(option + "="))
			{
				return option;
			}
		}
		return null;
	}

	private static boolean isLegacyProxyOption(String argument)
	{
		return argument.equals("-proxy")
			|| argument.equals("--proxy")
			|| argument.startsWith("-proxy=")
			|| argument.startsWith("--proxy=");
	}

	private static String required(Map<String, String> values, String option)
	{
		String value = values.get(option);
		if (value == null)
		{
			throw new IllegalArgumentException(option + " is required when using separate proxy arguments.");
		}
		return value;
	}

	private static int parsePort(String value)
	{
		try
		{
			int port = Integer.parseInt(value.trim());
			if (port < 1 || port > 65535)
			{
				throw new NumberFormatException();
			}
			return port;
		}
		catch (NumberFormatException ex)
		{
			throw new IllegalArgumentException("--proxy-port must be an integer from 1 to 65535.");
		}
	}

	private static String buildProxyArgument(String host, int port, String user, String pass)
	{
		String uriHost = host;
		if (host.indexOf(':') >= 0 && !(host.startsWith("[") && host.endsWith("]")))
		{
			uriHost = "[" + host + "]";
		}

		StringBuilder uri = new StringBuilder("socks5://");
		if (user != null)
		{
			uri.append(encodeUserInfoPart(user))
				.append(':')
				.append(encodeUserInfoPart(pass))
				.append('@');
		}
		uri.append(uriHost).append(':').append(port);

		try
		{
			URI parsed = URI.create(uri.toString());
			if (parsed.getHost() == null || parsed.getPort() != port)
			{
				throw new IllegalArgumentException();
			}
		}
		catch (IllegalArgumentException ex)
		{
			throw new IllegalArgumentException("--proxy-host is not a valid proxy host.");
		}

		return "-proxy=" + uri;
	}

	private static String encodeUserInfoPart(String value)
	{
		StringBuilder encoded = new StringBuilder();
		for (byte item : value.getBytes(StandardCharsets.UTF_8))
		{
			int current = item & 0xff;
			if ((current >= 'a' && current <= 'z')
				|| (current >= 'A' && current <= 'Z')
				|| (current >= '0' && current <= '9')
				|| current == '-'
				|| current == '.'
				|| current == '_'
				|| current == '~')
			{
				encoded.append((char) current);
			}
			else
			{
				encoded.append('%')
					.append(HEX[current >>> 4])
					.append(HEX[current & 0x0f]);
			}
		}
		return encoded.toString();
	}
}
