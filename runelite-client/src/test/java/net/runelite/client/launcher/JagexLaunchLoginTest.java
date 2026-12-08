package net.runelite.client.launcher;

import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;
import net.runelite.client.rs.auth.JagexAuthService;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JagexLaunchLoginTest
{
	@Test
	public void selectsProvidedDisplayNameWithoutAccountLookup() throws Exception
	{
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{
			"--session-id", "session",
			"--character-id", "42",
			"--display-name", "Example Character"
		});
		JagexAuthClient authClient = mock(JagexAuthClient.class);
		JagexAuthService authService = mock(JagexAuthService.class);

		JagexLaunchLogin.selectCharacter(arguments, authClient, authService);

		verify(authClient, never()).getAccounts("session");
		verify(authService).switchJagexAccount("session", "42", "Example Character");
	}

	@Test
	public void resolvesMissingDisplayNameByCharacterId() throws Exception
	{
		JagexLaunchArguments arguments = JagexLaunchArguments.parse(new String[]{
			"--session-id", "session",
			"--character-id", "42"
		});
		Account other = account(7, "Other Character");
		Account requested = account(42, "Example Character");
		JagexAuthClient authClient = mock(JagexAuthClient.class);
		JagexAuthService authService = mock(JagexAuthService.class);
		when(authClient.getAccounts("session")).thenReturn(new Account[]{other, requested});

		JagexLaunchLogin.selectCharacter(arguments, authClient, authService);

		verify(authService).switchJagexAccount("session", "42", "Example Character");
	}

	@Test
	public void rejectsMissingCharacterMatch()
	{
		try
		{
			JagexLaunchLogin.resolveDisplayName(new Account[]{account(7, "Other Character")}, "42");
			fail("Expected the character lookup to fail.");
		}
		catch (IllegalArgumentException ex)
		{
			assertEquals("No character matched --character-id.", ex.getMessage());
		}
	}

	private static Account account(long id, String displayName)
	{
		Account account = new Account();
		account.setAccountId(id);
		account.setDisplayName(displayName);
		return account;
	}
}
