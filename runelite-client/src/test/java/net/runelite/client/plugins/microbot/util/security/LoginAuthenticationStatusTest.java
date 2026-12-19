package net.runelite.client.plugins.microbot.util.security;

import java.util.Optional;
import java.util.OptionalInt;
import net.runelite.api.GameState;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

public class LoginAuthenticationStatusTest extends LoginManagerTestBase
{
	private static String authenticationError(String status)
	{
		return "Login authentication error. Response code: " + status
			+ " Unauthorized Response body: private-session-and-response";
	}

	private void submit(String account)
	{
		assertTrue(LoginManager.login(account, "", 301));
		assertTrue(LoginManager.isSubmitted());
	}

	@Test
	public void records403And429ForCurrentAttemptWithoutLatching()
	{
		submit("user");

		LoginManager.onClientError(authenticationError("403"));
		assertEquals(OptionalInt.of(403), LoginManager.authenticationStatus("USER"));
		assertFalse(LoginLatch.get("user").isPresent());
		assertTrue(LoginManager.isSubmitted());

		LoginManager.onClientError(authenticationError("429"));
		assertEquals(OptionalInt.of(429), LoginManager.authenticationStatus("user"));
		assertFalse(LoginLatch.get("user").isPresent());
		assertTrue(LoginManager.isSubmitted());
	}

	@Test
	public void records401WhenItEndsTheAttemptAndLatchesTheSession()
	{
		submit("user");

		LoginManager.onClientError(authenticationError("401"));

		assertEquals(OptionalInt.of(401), LoginManager.authenticationStatus("user"));
		assertEquals(Optional.of(LoginOutcome.SESSION_EXPIRED), LoginLatch.get("user"));
		assertEquals(0, LoginManager.currentTurnToken());
		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("other"));
		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus(null));
	}

	@Test
	public void ignoresUnrelatedAndInvalidStatusMessages()
	{
		submit("user");

		LoginManager.onClientError(null);
		LoginManager.onClientError("Something else failed. Response code: 401");
		for (String invalid : new String[]{"99", "600", "000", "4010", "-401", "abc"})
		{
			LoginManager.onClientError(authenticationError(invalid));
		}

		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		assertFalse(LoginLatch.get("user").isPresent());
		assertTrue(LoginManager.isSubmitted());
	}

	@Test
	public void ignoresErrorBeforeAnyLoginOrBeforeFirstEnter()
	{
		LoginManager.onClientError(authenticationError("403"));
		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		when(client.getLauncherDisplayName()).thenAnswer(invocation ->
		{
			LoginManager.onClientError(authenticationError("403"));
			return null;
		});

		submit("user");

		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		assertFalse(LoginLatch.get("user").isPresent());
	}

	@Test
	public void successfulLoginDoesNotExposeAnOldAuthenticationError()
	{
		submit("user");
		LoginManager.onClientError(authenticationError("403"));
		assertEquals(OptionalInt.of(403), LoginManager.authenticationStatus("user"));
		gameState.set(GameState.LOGGED_IN);
		LoginManager.markLoggedIn();

		LoginManager.onClientError(authenticationError("401"));

		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		assertFalse(LoginLatch.get("user").isPresent());
	}

	@Test
	public void manualRetryClearsTheEndedAttemptsDiagnostic()
	{
		submit("user");
		LoginManager.onClientError(authenticationError("401"));
		assertEquals(OptionalInt.of(401), LoginManager.authenticationStatus("user"));

		LoginManager.clearLatch("user");
		LoginManager.onClientError(authenticationError("401"));

		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		assertFalse(LoginLatch.get("user").isPresent());
	}

	@Test
	public void recordsLateErrorOnlyWithinTheOwnershipWindow()
	{
		submit("user");
		LoginManager.onAnswer(LoginManager.currentTurnToken(), LoginIndex.DISCONNECTED);
		now.addAndGet(4_000L);

		LoginManager.onClientError(authenticationError("403"));
		assertEquals(OptionalInt.of(403), LoginManager.authenticationStatus("user"));
		now.addAndGet(2_000L);
		LoginManager.onClientError(authenticationError("429"));

		assertEquals(OptionalInt.of(403), LoginManager.authenticationStatus("user"));
	}

	@Test
	public void ambiguousLateErrorDoesNotBecomeTheNewAccountsDiagnostic()
	{
		submit("other");
		LoginManager.onAnswer(LoginManager.currentTurnToken(), LoginIndex.DISCONNECTED);
		passThrottle();
		submit("user");

		LoginManager.onClientError(authenticationError("403"));

		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("user"));
		assertEquals(OptionalInt.empty(), LoginManager.authenticationStatus("other"));
		assertTrue(LoginManager.isSubmitted());
		now.addAndGet(6_000L);
		LoginManager.onClientError(authenticationError("429"));
		assertEquals(OptionalInt.of(429), LoginManager.authenticationStatus("user"));
	}
}
