package net.runelite.client.plugins.microbot.util.security;

import java.awt.event.KeyEvent;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.ScriptPauseController;
import net.runelite.client.plugins.microbot.util.Global;
import net.runelite.client.plugins.microbot.util.input.InputArbiter;
import net.runelite.client.plugins.microbot.util.keyboard.Rs2Keyboard;
import net.runelite.client.rs.auth.JagexAuthService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class LoginManagerExplicitJagexTest
{
	private Client client;
	private ClientThread clientThread;
	private MockedStatic<Microbot> microbot;
	private MockedStatic<Global> timing;
	private MockedStatic<Rs2Keyboard> keyboard;
	private MockedStatic<ScriptPauseController> pause;
	private MockedStatic<InputArbiter> input;

	@Before
	public void setUp() throws Exception
	{
		LoginManager.resetForTest();
		LoginLockout.getInstance().recordSuccessfulLogin();
		client = mock(Client.class);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getWorld()).thenReturn(361);
		clientThread = mock(ClientThread.class);
		when(clientThread.runOnClientThreadOptional(any())).thenAnswer(invocation ->
			Optional.ofNullable(((Callable<?>) invocation.getArgument(0)).call()));
		microbot = mockStatic(Microbot.class);
		microbot.when(Microbot::getClient).thenReturn(client);
		microbot.when(Microbot::getClientThread).thenReturn(clientThread);
		timing = mockStatic(Global.class);
		keyboard = mockStatic(Rs2Keyboard.class);
		pause = mockStatic(ScriptPauseController.class);
		input = mockStatic(InputArbiter.class);
	}

	@After
	public void tearDown()
	{
		LoginManager.resetForTest();
		input.close();
		pause.close();
		keyboard.close();
		timing.close();
		microbot.close();
	}

	@Test
	public void usesExplicitCredentialsInsteadOfTheActiveProfile()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		ConfigProfile profile = mock(ConfigProfile.class);
		when(configManager.getProfile()).thenReturn(profile);
		when(profile.getName()).thenReturn("Old Character");
		when(profile.getJagexSessionId()).thenReturn("old-profile-session");
		microbot.when(Microbot::getConfigManager).thenReturn(configManager);

		assertTrue(login(() -> false));

		verify(client).switchJagexAccount("explicit-session", "42", "Requested Character");
		verify(client, never()).setUsername(anyString());
		verify(client, never()).setPassword(anyString());
		verify(configManager, never()).switchProfile(any());
		assertEquals(Optional.of("42"), JagexAuthService.selectedAccount());
		keyboard.verify(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER), times(3));
	}

	@Test
	public void cannotFallBackWhenWorld361CannotBeSelected()
	{
		when(client.getWorld()).thenReturn(301);

		assertFalse(login(() -> false));

		assertEquals(LoginManager.Refusal.NOT_SUBMITTED, LoginManager.lastRefusal());
		verify(client, never()).switchJagexAccount(any(), any(), any());
		keyboard.verifyNoInteractions();
	}

	@Test
	public void alreadyLoggedInIsNotReportedAsACompletedExplicitLogin()
	{
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);

		assertFalse(login(() -> false));

		verify(client, never()).switchJagexAccount(any(), any(), any());
		keyboard.verifyNoInteractions();
	}

	@Test
	public void clientThreadCallIsRefusedWithoutBlocking()
	{
		when(client.isClientThread()).thenReturn(true);

		assertFalse(login(() -> false));

		verify(clientThread, never()).runOnClientThreadOptional(any());
		keyboard.verifyNoInteractions();
	}

	@Test
	public void cancelledRequestNeverChangesCredentialsOrPressesEnter()
	{
		assertFalse(login(() -> true));

		verify(client, never()).switchJagexAccount(any(), any(), any());
		keyboard.verifyNoInteractions();
	}

	@Test
	public void queuedCredentialWriteRechecksCancellationBeforeExecuting() throws Exception
	{
		AtomicBoolean cancelled = new AtomicBoolean();
		doAnswer(invocation ->
		{
			cancelled.set(true);
			return Optional.ofNullable(((Callable<?>) invocation.getArgument(0)).call());
		}).when(clientThread).runOnClientThreadOptional(any());
		Method method = LoginManager.class.getDeclaredMethod("switchExplicitJagexAccount", Client.class,
			JagexCredentials.class, int.class, BooleanSupplier.class);
		method.setAccessible(true);

		assertFalse((boolean) method.invoke(null, client,
			new JagexCredentials("explicit-session", "42", "Requested Character"), 361,
			(BooleanSupplier) cancelled::get));

		verify(client, never()).switchJagexAccount(any(), any(), any());
	}

	@Test
	public void cancellationAfterWritingCredentialsDoesNotPressEnter()
	{
		AtomicBoolean cancelled = new AtomicBoolean();
		doAnswer(invocation ->
		{
			cancelled.set(true);
			return null;
		}).when(client).switchJagexAccount(any(), any(), any());

		assertFalse(login(cancelled::get));

		keyboard.verifyNoInteractions();
	}

	@Test
	public void cancellationAfterFirstEnterPreventsFurtherKeys()
	{
		AtomicBoolean cancelled = new AtomicBoolean();
		keyboard.when(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER)).thenAnswer(invocation ->
		{
			cancelled.set(true);
			return null;
		});

		assertFalse(login(cancelled::get));

		keyboard.verify(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER), times(1));
	}

	@Test
	public void fastLoginDuringFirstEnterIsObservedInsteadOfRefused()
	{
		keyboard.when(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER)).thenAnswer(invocation ->
		{
			when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
			LoginManager.markLoggedIn();
			return null;
		});

		assertTrue(login(() -> false));

		keyboard.verify(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER), times(1));
		assertEquals(0, LoginManager.currentTurnToken());
		assertTrue(LoginManager.lastLoggedInToken() != 0);
	}

	@Test
	public void fastAuthenticatorAnswerDuringFirstEnterIsObservedInsteadOfRefused()
	{
		keyboard.when(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER)).thenAnswer(invocation ->
		{
			when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN_AUTHENTICATOR);
			LoginManager.onAnswer(LoginManager.currentTurnToken(), LoginIndex.AUTHENTICATOR);
			return null;
		});

		assertTrue(login(() -> false));

		keyboard.verify(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER), times(1));
		assertEquals(Optional.of(LoginOutcome.AUTHENTICATOR_REQUIRED), LoginLatch.get("Requested Character"));
	}

	@Test
	public void changedWorldAfterCredentialWritePreventsSubmission()
	{
		doAnswer(invocation ->
		{
			when(client.getWorld()).thenReturn(362);
			return null;
		}).when(client).switchJagexAccount(any(), any(), any());

		assertFalse(login(() -> false));

		keyboard.verifyNoInteractions();
	}

	@Test
	public void failedCredentialWritePreventsSubmission()
	{
		doThrow(new IllegalStateException("private explicit-session")).when(client).switchJagexAccount(any(), any(), any());

		assertFalse(login(() -> false));

		keyboard.verifyNoInteractions();
	}

	@Test
	public void retryScreen9EndsExplicitTurnWithoutPressingRetry()
	{
		when(client.getLoginIndex()).thenReturn(9);
		assertTrue(login(() -> false));
		assertTrue(LoginManager.currentTurnToken() != 0);

		assertTrue(LoginManager.completeExplicitLoginOnRetryScreen("Requested Character"));

		assertEquals(0, LoginManager.currentTurnToken());
		keyboard.verify(() -> Rs2Keyboard.keyPress(KeyEvent.VK_ENTER), times(1));
		microbot.verify(Microbot::getMouse, never());
	}

	@Test
	public void retryScreen9CannotEndAnotherAccountsTurn()
	{
		assertTrue(login(() -> false));
		long token = LoginManager.currentTurnToken();
		when(client.getLoginIndex()).thenReturn(9);

		assertFalse(LoginManager.completeExplicitLoginOnRetryScreen("Another Character"));

		assertEquals(token, LoginManager.currentTurnToken());
	}

	@Test
	public void retryScreen9RequiresAnObservedLoginScreen()
	{
		assertTrue(login(() -> false));
		long token = LoginManager.currentTurnToken();
		when(client.getLoginIndex()).thenReturn(9);
		when(client.getGameState()).thenReturn(GameState.LOGGING_IN);

		assertFalse(LoginManager.completeExplicitLoginOnRetryScreen("Requested Character"));

		assertEquals(token, LoginManager.currentTurnToken());
	}

	@Test
	public void cancelledRetryScreen9DoesNotAlterTurn()
	{
		AtomicBoolean cancelled = new AtomicBoolean();
		assertTrue(login(cancelled::get));
		long token = LoginManager.currentTurnToken();
		when(client.getLoginIndex()).thenReturn(9);
		cancelled.set(true);

		assertFalse(LoginManager.completeExplicitLoginOnRetryScreen("Requested Character"));

		assertEquals(token, LoginManager.currentTurnToken());
	}

	@Test
	public void queuedRetryScreen9AcknowledgementCannotEndANewerTurn() throws Exception
	{
		LoginManager.nowMillis = () -> 10_000;
		assertTrue(login(() -> false));
		long oldToken = LoginManager.currentTurnToken();
		Callable<?>[] queued = new Callable<?>[1];
		doAnswer(invocation ->
		{
			queued[0] = invocation.getArgument(0);
			return Optional.empty();
		}).when(clientThread).runOnClientThreadOptional(any());
		assertFalse(LoginManager.completeExplicitLoginOnRetryScreen("Requested Character"));
		doAnswer(invocation -> Optional.ofNullable(((Callable<?>) invocation.getArgument(0)).call()))
			.when(clientThread).runOnClientThreadOptional(any());
		LoginManager.onAnswer(oldToken, LoginIndex.DISCONNECTED);
		LoginManager.nowMillis = () -> 20_000;
		assertTrue(LoginManager.loginJagexAccount("new-session", "7", "Next Character", 361, () -> false));
		long nextToken = LoginManager.currentTurnToken();
		when(client.getLoginIndex()).thenReturn(9);

		assertEquals(Boolean.FALSE, queued[0].call());

		assertEquals(nextToken, LoginManager.currentTurnToken());
		assertTrue(nextToken != oldToken);
	}

	@Test
	public void latePlayNowClickIsNotQueuedAfterCancellation()
	{
		AtomicBoolean cancelled = new AtomicBoolean();
		assertTrue(login(cancelled::get));
		long token = LoginManager.currentTurnToken();
		cancelled.set(true);
		when(client.getLoginIndex()).thenReturn(10);

		assertFalse(LoginManager.clickPlayNow(client, token));

		microbot.verify(Microbot::getMouse, never());
	}

	private boolean login(BooleanSupplier cancelled)
	{
		return LoginManager.loginJagexAccount("explicit-session", "42", "Requested Character", 361, cancelled);
	}
}
