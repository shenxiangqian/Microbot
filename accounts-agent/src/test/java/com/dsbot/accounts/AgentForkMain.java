package com.dsbot.accounts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Executed in an isolated VM with only test fixtures and the packaged agent on its class path. */
public final class AgentForkMain
{
	private AgentForkMain()
	{
	}

	public static void main(String[] arguments) throws Exception
	{
		String mode = arguments[0];
		Path root = Path.of(arguments[1]);
		Path shared = Path.of(System.getProperty("fixture.shared"));
		if ("missing".equals(mode))
		{
			expectConfigureFailure(root, "42", "ACCOUNTS_AGENT_MISSING:");
			System.out.println("EXPECTED_MISSING");
			return;
		}
		if (!"disabled".equals(mode))
		{
			if (AgentBridge.protocolVersion() != 1)
			{
				throw new AssertionError("Unexpected bridge protocol");
			}
			AgentBridge.configure(root.toString(), "42", false);
			AgentBridge.configure(root.toString(), "42", false);
			expectConfigureFailure(root, "43", "ACCOUNTS_ALREADY_CONFIGURED:");
		}
		Class<?> target = Class.forName("net.runelite.client.RuneLite", false, ClassLoader.getSystemClassLoader());
		if (System.getProperty("fixture.clinit") != null)
		{
			throw new AssertionError("Readiness check initialized the application");
		}
		if ("mismatch".equals(mode) || "early".equals(mode))
		{
			try
			{
				AgentBridge.requireReady(target);
				throw new AssertionError("An unadapted client must not pass readiness");
			}
			catch (IllegalStateException expected)
			{
				if (!expected.getMessage().startsWith("ACCOUNTS_TRANSFORM_MISMATCH:"))
				{
					throw expected;
				}
			}
			if (Files.exists(root) || Files.exists(shared) || System.getProperty("fixture.clinit") != null)
			{
				throw new AssertionError("Unsupported startup touched application storage");
			}
			System.out.println("EXPECTED_MISMATCH");
			return;
		}
		if (!"disabled".equals(mode))
		{
			AgentBridge.requireReady(target);
		}
		if (Files.exists(root) || Files.exists(shared))
		{
			throw new AssertionError("Storage was prepared before the original migration");
		}
		if ("storageFailure".equals(mode))
		{
			Files.createDirectories(root.resolve("42/.runelite/jagexcache/oldschool/LIVE/main_file_cache.dat2"));
		}
		System.setProperty("jagex.userhome", "previous-value");
		try
		{
			target.getMethod("start").invoke(target.getConstructor().newInstance());
			if ("storageFailure".equals(mode))
			{
				throw new AssertionError("Failed preparation must stop initialization");
			}
		}
		catch (InvocationTargetException failure)
		{
			if (!"storageFailure".equals(mode) || !(failure.getCause() instanceof UncheckedIOException)
				|| !failure.getCause().getMessage().startsWith("ACCOUNTS_STORAGE_FAILED:")
				|| System.getProperty("fixture.initializedHome") != null
				|| !"previous-value".equals(System.getProperty("jagex.userhome")))
			{
				throw failure;
			}
			System.out.println("EXPECTED_STORAGE_FAILURE");
			return;
		}
		Path expectedHome = "disabled".equals(mode) ? shared : root.resolve("42/.runelite");
		if (!expectedHome.toString().equals(System.getProperty("fixture.initializedHome")))
		{
			throw new AssertionError("Game initialized with the wrong storage directory");
		}
		if ("disabled".equals(mode))
		{
			if (Files.exists(root))
			{
				throw new AssertionError("Disabled isolation created an account directory");
			}
		}
		else
		{
			Path relativeCache = Path.of("jagexcache/oldschool/LIVE/main_file_cache.dat2");
			if (!Files.isSameFile(shared.resolve(relativeCache), expectedHome.resolve(relativeCache))
				|| !"migrated".equals(Files.readString(expectedHome.resolve(relativeCache))))
			{
				throw new AssertionError("Original cache migration or cache sharing failed");
			}
		}
		System.out.println("SUCCESS_" + mode);
	}

	private static void expectConfigureFailure(Path root, String characterId, String code)
	{
		try
		{
			AgentBridge.configure(root.toString(), characterId, false);
			throw new AssertionError("Expected configuration failure");
		}
		catch (IllegalStateException expected)
		{
			if (!expected.getMessage().startsWith(code))
			{
				throw expected;
			}
		}
	}
}
