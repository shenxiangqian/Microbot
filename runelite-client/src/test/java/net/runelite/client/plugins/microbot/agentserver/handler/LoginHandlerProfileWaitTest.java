package net.runelite.client.plugins.microbot.agentserver.handler;

import com.google.gson.Gson;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.ScriptPauseController;
import net.runelite.client.plugins.microbot.util.input.InputArbiter;
import net.runelite.client.plugins.microbot.util.security.LoginLatch;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.plugins.microbot.util.security.LoginLockout;
import net.runelite.client.plugins.microbot.util.security.LoginOutcome;
import net.runelite.client.plugins.microbot.util.security.login.LoginResponseSnapshot;
import net.runelite.client.plugins.microbot.util.security.login.Rs2LoginResponse;
import net.runelite.client.plugins.microbot.util.security.login.Rs2LoginStatus;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class LoginHandlerProfileWaitTest {

	@Test
	public void anotherProfileLoggingInAfterADropIsNotReportedAsThisLogin() {
		Client client = mock(Client.class);
		ConfigProfile requested = profile(1);
		ConfigProfile other = profile(2);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class);
			 MockedStatic<LoginManager> loginManager = mockStatic(LoginManager.class))
		{
			microbot.when(Microbot::getConfigManager).thenReturn(mock(ConfigManager.class));
			loginManager.when(LoginManager::getActiveProfile).thenReturn(requested, other);
			// Logged in, dropped during the stability wait, then a different profile logs in.
			LoginHandler handler = spy(new LoginHandler(new Gson(), client, snapshots(
				snapshot(GameState.LOGGING_IN, -1), snapshot(GameState.LOGGED_IN, -1),
				snapshot(GameState.LOGIN_SCREEN, 0), snapshot(GameState.LOGGED_IN, -1))));
			pollWithoutDelay(handler);

			LoginHandler.LoginResult result = handler.waitForLoginResult(8, "player", 1);

			assertSame(LoginHandler.PROFILE_CHANGED, result);
		}
	}

	@Test
	public void switchedProfileStopsTheWaitBeforeLogin() {
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class);
			 MockedStatic<LoginManager> loginManager = mockStatic(LoginManager.class)) {
			microbot.when(Microbot::getConfigManager).thenReturn(mock(ConfigManager.class));
			ConfigProfile other = profile(2);
			loginManager.when(LoginManager::getActiveProfile).thenReturn(other);
			LoginHandler handler = spy(new LoginHandler(new Gson(), mock(Client.class),
				() -> snapshot(GameState.LOGGING_IN, -1)));
			pollWithoutDelay(handler);

			assertSame(LoginHandler.PROFILE_CHANGED, handler.waitForLoginResult(8, "player", 1));
		}
	}

	@Test
	public void accountLatchStopsTheWaitWithoutLosingTheResponseDetails() {
		String account = "login-handler-latched-test";
		LoginLatch.set(account, LoginOutcome.BAD_CREDENTIALS);
		try {
			LoginHandler handler = spy(new LoginHandler(new Gson(), mock(Client.class),
				() -> snapshot(GameState.LOGIN_SCREEN, 3, "Incorrect username or password.")));
			pollWithoutDelay(handler);

			LoginHandler.LoginResult result = handler.waitForLoginResult(8, account, -1);

			assertFalse(result.success);
			assertEquals("Automatic logins stopped for this profile", result.message);
			assertEquals(Rs2LoginStatus.INVALID_LOGIN, result.snapshot.getStatus());
			assertEquals("Incorrect username or password.", result.snapshot.getResponseText());
		} finally {
			LoginLatch.clear(account);
		}
	}

	@Test
	public void briefLoginThenFailureKeepsTheDetailedFailureResponse() {
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class)) {
			LoginHandler handler = spy(new LoginHandler(new Gson(), mock(Client.class), snapshots(
				snapshot(GameState.LOGGING_IN, -1), snapshot(GameState.LOGGED_IN, -1),
				snapshot(GameState.LOGIN_SCREEN, 3, "You need a total of 750",
					"in non-member skills", "to play on this world."))));
			pollWithoutDelay(handler);

			LoginHandler.LoginResult result = handler.waitForLoginResult(8, "player", -1);

			assertFalse(result.success);
			assertEquals(Rs2LoginStatus.TOTAL_LEVEL, result.snapshot.getStatus());
			assertEquals("You need a total of 750 in non-member skills to play on this world.",
				result.snapshot.getResponseText());
		}
	}

	@Test
	public void observationContinuesWhileScriptsArePaused() {
		try (MockedStatic<ScriptPauseController> pause = mockStatic(ScriptPauseController.class)) {
			pause.when(ScriptPauseController::isPaused).thenReturn(true);
			pause.when(ScriptPauseController::awaitResume).thenThrow(new AssertionError("Observation must not wait for resume"));
			AtomicInteger polls = new AtomicInteger();
			LoginHandler handler = new LoginHandler(new Gson(), mock(Client.class));

			assertTrue(ScriptPauseController.isPaused());
			assertTrue(handler.sleepUntil(() -> polls.incrementAndGet() >= 2, 1000));
		}
	}

	@Test
	public void observationContinuesDuringHumanInputTakeover() {
		try (MockedStatic<InputArbiter> input = mockStatic(InputArbiter.class)) {
			input.when(InputArbiter::isHuman).thenReturn(true);
			AtomicInteger polls = new AtomicInteger();
			LoginHandler handler = new LoginHandler(new Gson(), mock(Client.class));

			assertTrue(InputArbiter.isHuman());
			assertTrue(handler.sleepUntil(() -> polls.incrementAndGet() >= 2, 1000));
		}
	}

	@Test(timeout = 3000)
	public void observationTimeoutKeepsRunningDuringPause() {
		try (MockedStatic<ScriptPauseController> pause = mockStatic(ScriptPauseController.class)) {
			pause.when(ScriptPauseController::isPaused).thenReturn(true);
			pause.when(ScriptPauseController::activeTimeNanos).thenReturn(0L);
			pause.when(ScriptPauseController::awaitResume).thenThrow(new AssertionError("Observation must not wait for resume"));
			LoginHandler handler = new LoginHandler(new Gson(), mock(Client.class));
			long startedAt = System.nanoTime();

			assertFalse(handler.sleepUntil(() -> false, 25));
			assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) >= 20);
		}
	}

	@Test(timeout = 5000)
	public void interruptionEndsObservationAndPreservesTheInterruptFlag() throws Exception {
		LoginHandler handler = new LoginHandler(new Gson(), mock(Client.class));
		CountDownLatch observed = new CountDownLatch(1);
		AtomicBoolean result = new AtomicBoolean(true);
		AtomicBoolean interrupted = new AtomicBoolean();
		Thread worker = new Thread(() -> {
			result.set(handler.sleepUntil(() -> {
				observed.countDown();
				return false;
			}, 10_000));
			interrupted.set(Thread.currentThread().isInterrupted());
		});
		worker.start();
		try {
			assertTrue(observed.await(1, TimeUnit.SECONDS));
			worker.interrupt();
			worker.join(2000);
			assertFalse(worker.isAlive());
			assertFalse(result.get());
			assertTrue(interrupted.get());
		} finally {
			worker.interrupt();
			worker.join(2000);
		}
	}

	@Test(expected = IllegalStateException.class)
	public void observationRefusesToBlockTheClientThread() {
		Client client = mock(Client.class);
		when(client.isClientThread()).thenReturn(true);
		new LoginHandler(new Gson(), client).sleepUntil(() -> false, 1000);
	}

	@Test
	public void interruptedRequestIsReportedAsInterruptedRatherThanTimedOut() {
		LoginHandler handler = new LoginHandler(new Gson(), mock(Client.class),
			() -> snapshot(GameState.LOGGING_IN, -1));
		Thread.currentThread().interrupt();
		try {
			LoginHandler.LoginResult result = handler.waitForLoginResult(8, "player", -1);
			assertFalse(result.success);
			assertEquals("Login interrupted", result.message);
			assertEquals(Rs2LoginStatus.FAILED_TO_LOGIN, result.snapshot.getStatus());
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	public void cooldownResponseKeepsStatusAndIndexConsistentAfterTheScreenClears() throws Exception {
		Gson gson = new Gson();
		LoginHandler handler = new LoginHandler(gson, mock(Client.class),
			() -> snapshot(GameState.LOGIN_SCREEN, 0));
		HttpExchange exchange = mock(HttpExchange.class);
		ByteArrayOutputStream response = new ByteArrayOutputStream();
		when(exchange.getResponseHeaders()).thenReturn(new Headers());
		when(exchange.getResponseBody()).thenReturn(response);
		LoginLockout lockout = mock(LoginLockout.class);
		when(lockout.remainingMillis()).thenReturn(5000L);
		try (MockedStatic<LoginLockout> lockouts = mockStatic(LoginLockout.class)) {
			lockouts.when(LoginLockout::getInstance).thenReturn(lockout);
			Method sendCooldown = LoginHandler.class.getDeclaredMethod("sendLoginCooldown", HttpExchange.class);
			sendCooldown.setAccessible(true);
			sendCooldown.invoke(handler, exchange);
		}

		Map<?, ?> body = gson.fromJson(response.toString(StandardCharsets.UTF_8), Map.class);
		verify(exchange).sendResponseHeaders(eq(429), anyLong());
		assertEquals("TOO_MANY_ATTEMPTS", body.get("loginStatus"));
		assertEquals(33.0, body.get("loginIndex"));
		assertEquals(5000.0, body.get("loginCooldownMs"));
		assertEquals(body.get("message"), body.get("loginError"));
	}

	@Test
	public void lockoutIndexEndsTheWaitEvenWhenResponseTextIsUnavailable() {
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class)) {
			LoginHandler handler = spy(new LoginHandler(new Gson(), mock(Client.class),
				() -> Rs2LoginResponse.classifySnapshot(GameState.LOGIN_SCREEN, 33,
					Collections.emptyList(), false, "test")));
			pollWithoutDelay(handler);

			LoginHandler.LoginResult result = handler.waitForLoginResult(8, "player", -1);

			assertFalse(result.success);
			assertEquals(Rs2LoginStatus.TOO_MANY_ATTEMPTS, result.snapshot.getStatus());
			assertEquals(33, result.snapshot.getLoginIndex());
		}
	}

	private static void pollWithoutDelay(LoginHandler handler) {
		doAnswer(invocation -> {
			BooleanSupplier condition = invocation.getArgument(0);
			for (int i = 0; i < 8; i++) {
				if (condition.getAsBoolean()) {
					return true;
				}
			}
			return false;
		}).when(handler).sleepUntil(any(BooleanSupplier.class), anyInt());
	}

	private static Supplier<LoginResponseSnapshot> snapshots(LoginResponseSnapshot... snapshots) {
		AtomicInteger index = new AtomicInteger();
		return () -> snapshots[Math.min(index.getAndIncrement(), snapshots.length - 1)];
	}

	private static LoginResponseSnapshot snapshot(GameState state, int loginIndex, String... lines) {
		return Rs2LoginResponse.classifySnapshot(state, loginIndex,
			lines.length == 0 ? Collections.emptyList() : Arrays.asList(lines), true, "test");
	}

	private static ConfigProfile profile(long id) {
		ConfigProfile profile = mock(ConfigProfile.class);
		when(profile.getId()).thenReturn(id);
		return profile;
	}
}
