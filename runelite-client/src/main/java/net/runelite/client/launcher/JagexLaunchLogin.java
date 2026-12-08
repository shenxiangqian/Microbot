package net.runelite.client.launcher;

import com.google.inject.Injector;
import java.io.IOException;
import net.runelite.client.RuneLite;
import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;
import net.runelite.client.rs.auth.JagexAuthService;

/** Selects a Jagex Account character supplied to the application launcher. */
public final class JagexLaunchLogin
{
	private JagexLaunchLogin()
	{
	}

	/**
	 * Selects the requested character after RuneLite has initialized. This deliberately does not
	 * submit the login form, so the client remains on the login screen.
	 */
	public static void selectCharacter(JagexLaunchArguments arguments) throws IOException
	{
		if (!arguments.hasCredentials())
		{
			return;
		}

		Injector injector = RuneLite.getInjector();
		if (injector == null)
		{
			throw new IllegalStateException("RuneLite did not initialize its dependency injector.");
		}

		selectCharacter(
			arguments,
			injector.getInstance(JagexAuthClient.class),
			injector.getInstance(JagexAuthService.class));
	}

	static void selectCharacter(
		JagexLaunchArguments arguments,
		JagexAuthClient authClient,
		JagexAuthService authService) throws IOException
	{
		String displayName = arguments.getDisplayName();
		if (displayName == null)
		{
			displayName = resolveDisplayName(
				authClient.getAccounts(arguments.getSessionId()),
				arguments.getCharacterId());
		}

		authService.switchJagexAccount(
			arguments.getSessionId(),
			arguments.getCharacterId(),
			displayName);
	}

	static String resolveDisplayName(Account[] accounts, String characterId)
	{
		if (accounts != null)
		{
			for (Account account : accounts)
			{
				if (characterId.equals(Long.toString(account.getAccountId())))
				{
					return account.getDisplayName();
				}
			}
		}

		throw new IllegalArgumentException("No character matched --character-id.");
	}
}
