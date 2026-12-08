package net.runelite.client;

import java.net.URI;
import net.runelite.client.launcher.JagexLaunchArguments;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

public class MicrobotLauncherTest
{
	@Test
	public void rewritesSeparatedProxyArgumentsAndEncodesCredentials()
	{
		String[] rewritten = MicrobotLauncher.rewriteArguments(new String[]{
			"-developer-mode",
			"--proxy-type", "socks5",
			"--proxy-host", "proxy.example",
			"--proxy-port", "20001",
			"--proxy-user", "example-user",
			"--proxy-pass", "special!@#password",
			"--safe-mode"
		});

		assertEquals(3, rewritten.length);
		assertEquals("-developer-mode", rewritten[0]);
		assertEquals("--safe-mode", rewritten[1]);
		assertEquals(
			"-proxy=socks5://example-user:special%21%40%23password@proxy.example:20001",
			rewritten[2]);

		URI uri = URI.create(rewritten[2].substring("-proxy=".length()));
		assertEquals("example-user:special!@#password", uri.getUserInfo());
		assertFalse(rewritten[2].contains("special!@#password"));
	}

	@Test
	public void supportsEqualsSyntaxAndAnUnauthenticatedProxy()
	{
		assertArrayEquals(
			new String[]{"-proxy=socks5://127.0.0.1:1080"},
			MicrobotLauncher.rewriteArguments(new String[]{
				"--proxy-type=socks",
				"--proxy-host=127.0.0.1",
				"--proxy-port=1080"
			}));
	}

	@Test
	public void preservesLegacyProxyArguments()
	{
		String[] arguments = {
			"-developer-mode",
			"-proxy=socks5://user:pass@proxy.example:1080"
		};

		assertSame(arguments, MicrobotLauncher.rewriteArguments(arguments));
	}

	@Test
	public void rejectsMixedLegacyAndSeparatedProxyArguments()
	{
		assertRejected(
			new String[]{
				"-proxy=socks5://proxy.example:1080",
				"--proxy-type", "socks5",
				"--proxy-host", "proxy.example",
				"--proxy-port", "1080"
			},
			"Use either -proxy or the separate --proxy-* arguments, not both.");
	}

	@Test
	public void rejectsMissingRequiredProxyArguments()
	{
		assertRejected(
			new String[]{"--proxy-type", "socks5", "--proxy-host", "proxy.example"},
			"--proxy-port is required when using separate proxy arguments.");
	}

	@Test
	public void rejectsUnpairedCredentials()
	{
		assertRejected(
			new String[]{
				"--proxy-type", "socks5",
				"--proxy-host", "proxy.example",
				"--proxy-port", "1080",
				"--proxy-user", "user"
			},
			"--proxy-user and --proxy-pass must be specified together.");
	}

	@Test
	public void rejectsUnsupportedProxyTypes()
	{
		assertRejected(
			new String[]{
				"--proxy-type", "http",
				"--proxy-host", "proxy.example",
				"--proxy-port", "8080"
			},
			"--proxy-type must be socks or socks5.");
	}

	@Test
	public void rejectsInvalidProxyPorts()
	{
		assertRejected(
			new String[]{
				"--proxy-type", "socks5",
				"--proxy-host", "proxy.example",
				"--proxy-port", "65536"
			},
			"--proxy-port must be an integer from 1 to 65535.");
	}

	@Test
	public void publishesJagexCharacterIdForHwidAgent()
	{
		String previous = System.getProperty(
			MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY);
		try
		{
			System.clearProperty(MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY);
			JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{
				"--session-id", "test-session",
				"--character-id", "42"
			});

			MicrobotLauncher.configureHwidCharacter(arguments);

			assertEquals(
				"42",
				System.getProperty(MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY));
		}
		finally
		{
			restoreHwidCharacterProperty(previous);
		}
	}

	@Test
	public void preservesExternallySuppliedHwidCharacterWithoutJagexArguments()
	{
		String previous = System.getProperty(
			MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY);
		try
		{
			System.setProperty(
				MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY,
				"external-character");

			MicrobotLauncher.configureHwidCharacter(
				JagexLaunchArguments.parse(new String[0]));

			assertEquals(
				"external-character",
				System.getProperty(MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY));
		}
		finally
		{
			restoreHwidCharacterProperty(previous);
		}
	}

	private static void restoreHwidCharacterProperty(String value)
	{
		if (value == null)
		{
			System.clearProperty(MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY);
		}
		else
		{
			System.setProperty(
				MicrobotLauncher.HWID_CHARACTER_ID_PROPERTY,
				value);
		}
	}

	private static void assertRejected(String[] arguments, String message)
	{
		try
		{
			MicrobotLauncher.rewriteArguments(arguments);
			fail("Expected the launcher arguments to be rejected.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals(message, ex.getMessage());
		}
	}
}
