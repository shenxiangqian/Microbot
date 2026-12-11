package net.runelite.client.plugins.microbot.agentserver.handler;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.util.security.HopBudget;
import net.runelite.client.plugins.microbot.util.security.LoginLatch;
import net.runelite.client.plugins.microbot.util.security.LoginLockout;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.plugins.microbot.util.security.LoginOutcome;
import net.runelite.client.plugins.microbot.util.security.login.LoginResponseSnapshot;
import net.runelite.client.plugins.microbot.util.security.login.Rs2LoginResponse;
import net.runelite.client.plugins.microbot.util.security.login.Rs2LoginStatus;
import net.runelite.client.plugins.microbot.util.security.login.Rs2LoginStatusSource;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;

@Slf4j
public class LoginHandler extends AgentHandler {

	private static final int DEFAULT_TIMEOUT_SECONDS = 30;
	private static final int MAX_TIMEOUT_SECONDS = 120;
	private static final int LOGIN_STABILIZATION_MS = 3000;
	private static final int REPEATED_RESPONSE_GRACE_MS = 1500;
	private static final long OBSERVATION_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

	private final Client client;
	private final Supplier<LoginResponseSnapshot> loginSnapshotSupplier;

	public LoginHandler(Gson gson, Client client) {
		this(gson, client, () -> Rs2LoginResponse.getSnapshot(client));
	}

	LoginHandler(Gson gson, Client client, Supplier<LoginResponseSnapshot> loginSnapshotSupplier) {
		super(gson);
		this.client = client;
		this.loginSnapshotSupplier = loginSnapshotSupplier;
	}

	@Override
	public String getPath() {
		return "/login";
	}

	@Override
	protected void handleRequest(HttpExchange exchange) throws IOException {
		String method = exchange.getRequestMethod().toUpperCase();

		if ("GET".equals(method)) {
			handleStatus(exchange);
		} else if ("POST".equals(method)) {
			handleLogin(exchange);
		} else {
			sendJson(exchange, 405, errorResponse("Use GET or POST"));
		}
	}

	private void handleStatus(HttpExchange exchange) throws IOException {
		sendJson(exchange, 200, buildStatusMap());
	}

	private Map<String, Object> buildStatusMap() {
		Map<String, Object> result = new LinkedHashMap<>();
		LoginResponseSnapshot snapshot = getLoginSnapshot();

		GameState gameState = snapshot.getGameState();
		result.put("loggedIn", snapshot.getStatus() == Rs2LoginStatus.LOGGED_IN);
		result.put("gameState", gameState.name());
		result.put("loginAttemptActive", LoginManager.isLoginAttemptActive());
		putDetailedStatus(result, snapshot);
		long loginCooldownMs = LoginLockout.getInstance().remainingMillis();
		if (loginCooldownMs > 0) {
			result.put("loginCooldownMs", loginCooldownMs);
		}
		HopBudget hopBudget = HopBudget.getInstance();
		if (hopBudget.isEnabled()) {
			result.put("hopsAvailable", hopBudget.available());
			result.put("nextHopInMs", hopBudget.millisUntilHopAllowed());
		}

		if (snapshot.getStatus() == Rs2LoginStatus.LOGGED_IN) {
			long durationMs = LoginManager.getLoginDuration().toMillis();
			result.put("loginDurationMs", durationMs);
		}

		try {
			ConfigProfile profile = LoginManager.getActiveProfile();
			if (profile != null) {
				Map<String, Object> profileInfo = new LinkedHashMap<>();
				profileInfo.put("name", profile.getName());
				profileInfo.put("isMember", profile.isMember());
				profileInfo.put("selectedWorld", profile.getSelectedWorld());
				result.put("activeProfile", profileInfo);
			}
		} catch (Exception e) {
			log.debug("Failed to read active profile", e);
		}

		result.put("currentWorld", client.getWorld());

		return result;
	}

	private void handleLogin(HttpExchange exchange) throws IOException {
		LoginResponseSnapshot initialSnapshot = getLoginSnapshot();
		if (initialSnapshot.getStatus() == Rs2LoginStatus.LOGGED_IN) {
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("success", true);
			result.put("message", "Already logged in");
			result.put("currentWorld", client.getWorld());
			putDetailedStatus(result, initialSnapshot);
			sendJson(exchange, 200, result);
			return;
		}

		if (LoginManager.isLoginAttemptActive()) {
			sendJson(exchange, 409, errorResponse("Login attempt already in progress"));
			return;
		}

		Map<String, Object> body = readJsonBody(exchange);

		int targetWorld = -1;
		boolean wait = true;
		int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;

		if (body != null) {
			Integer world = getIntField(body, "world");
			if (world != null) {
				targetWorld = world;
			}
			if (body.containsKey("wait")) {
				wait = Boolean.TRUE.equals(getBooleanField(body, "wait"));
			}
			Integer timeout = getIntField(body, "timeout");
			if (timeout != null) {
				timeoutSeconds = Math.min(timeout, MAX_TIMEOUT_SECONDS);
				if (timeoutSeconds <= 0) timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
			}
		}

		// Keep this request bound to the profile it read, even if another request switches it.
		ConfigProfile profile = activeProfile();
		String account = profile == null ? null : profile.getName();
		long profileId = profile == null ? -1 : profile.getId();
		Optional<LoginOutcome> latched = LoginLatch.get(account);
		if (latched.isPresent()) {
			sendLatched(exchange, latched.get());
			return;
		}

		boolean loginInitiated;
		try {
			loginInitiated = LoginManager.login(profile, targetWorld);
		} catch (Exception e) {
			log.error("Login attempt failed", e);
			sendJson(exchange, 500, errorResponse("Login failed: " + e.getMessage()));
			return;
		}

		LoginManager.Refusal refusal = loginInitiated ? null : LoginManager.lastRefusal();
		if (refusal == LoginManager.Refusal.BUSY) {
			sendJson(exchange, 409, errorResponse("Login attempt already in progress"));
			return;
		}
		if (refusal == LoginManager.Refusal.INPUT_HELD) {
			sendJson(exchange, 409, errorResponse("Scripts are paused or the mouse/keyboard is in use - login waits until they are free"));
			return;
		}
		if (refusal == LoginManager.Refusal.PROFILE_CHANGED) {
			sendProfileChanged(exchange);
			return;
		}
		latched = LoginLatch.get(account);
		if (refusal == LoginManager.Refusal.LATCHED && latched.isPresent()) {
			sendLatched(exchange, latched.get());
			return;
		}
		if (!loginInitiated && LoginLockout.getInstance().isActive()) {
			sendLoginCooldown(exchange);
			return;
		}

		if (!loginInitiated) {
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("success", false);
			result.put("message", "Login rejected - check that an active profile is configured and client is on the login screen");
			sendJson(exchange, 400, result);
			return;
		}

		if (!wait) {
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("success", true);
			result.put("message", "Login initiated (not waiting for result)");
			if (targetWorld > 0) {
				result.put("world", targetWorld);
			}
			sendJson(exchange, 200, result);
			return;
		}

		LoginResult loginResult = waitForLoginResult(timeoutSeconds, account, profileId, initialSnapshot);
		if (loginResult == PROFILE_CHANGED) {
			sendProfileChanged(exchange);
			return;
		}
		latched = LoginLatch.get(account);
		if (!loginResult.success && latched.isPresent()) {
			sendLatched(exchange, latched.get());
			return;
		}
		if (!loginResult.success && LoginLockout.isLockoutLoginIndex(loginResult.snapshot.getLoginIndex())) {
			LoginManager.checkLoginLockout();
			sendLoginCooldown(exchange);
			return;
		}

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("success", loginResult.success);
		result.put("message", loginResult.message);
		result.put("currentWorld", client.getWorld());

		putDetailedStatus(result, loginResult.snapshot);

		sendJson(exchange, loginResult.success ? 200 : 401, result);
	}

	private void sendLatched(HttpExchange exchange, LoginOutcome outcome) throws IOException {
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("success", false);
		result.put("outcome", outcome.name());
		result.put("message", "Automatic logins stopped for this profile: "
			+ outcome.name().toLowerCase(Locale.ROOT).replace('_', ' ')
			+ " - fix the account, then press Load profile in the Microbot profile panel");
		putDetailedStatus(result, getLoginSnapshot());
		result.putIfAbsent("loginError", outcome.name());
		sendJson(exchange, 401, result);
	}

	private void sendProfileChanged(HttpExchange exchange) throws IOException {
		sendJson(exchange, 409, errorResponse("The active profile changed while the login was waiting"));
	}

	private void sendLoginCooldown(HttpExchange exchange) throws IOException {
		Map<String, Object> result = new LinkedHashMap<>();
		String message = "Too many login attempts - login paused until the cooldown ends";
		result.put("success", false);
		result.put("message", message);
		putDetailedStatus(result, withStatus(getLoginSnapshot(), Rs2LoginStatus.TOO_MANY_ATTEMPTS,
			LoginLockout.LOGIN_INDEX_TOO_MANY_ATTEMPTS));
		result.put("loginError", message);
		result.put("loginCooldownMs", LoginLockout.getInstance().remainingMillis());
		sendJson(exchange, 429, result);
	}

	private static ConfigProfile activeProfile() {
		return Microbot.getConfigManager() != null ? LoginManager.getActiveProfile() : null;
	}

	LoginResult waitForLoginResult(int timeoutSeconds, String account, long profileId) {
		return waitForLoginResult(timeoutSeconds, account, profileId, getLoginSnapshot());
	}

	private LoginResult waitForLoginResult(int timeoutSeconds, String account, long profileId,
		LoginResponseSnapshot initialSnapshot) {
		long startedAt = System.nanoTime();
		AtomicBoolean sawProgress = new AtomicBoolean(false);
		AtomicReference<Long> loggedInSince = new AtomicReference<>();
		AtomicReference<LoginResult> outcome = new AtomicReference<>();
		AtomicReference<LoginResponseSnapshot> latest = new AtomicReference<>(initialSnapshot);
		AtomicLong expectedProfileId = new AtomicLong(profileId);
		AtomicBoolean watchingAfterDrop = new AtomicBoolean(false);

		sleepUntil(() -> {
			LoginResponseSnapshot snapshot = getLoginSnapshot();
			latest.set(snapshot);
			Rs2LoginStatus status = snapshot.getStatus();
			if (LoginLatch.get(account).isPresent()) {
				outcome.set(LoginResult.fail("Automatic logins stopped for this profile", snapshot));
				return true;
			}

			// A successful login may select its default profile. After a drop, bind the
			// remaining wait to that profile so a different account cannot complete it.
			if (status != Rs2LoginStatus.LOGGED_IN && loggedInSince.getAndSet(null) != null) {
				ConfigProfile afterLogin = activeProfile();
				expectedProfileId.set(afterLogin == null ? -1 : afterLogin.getId());
				watchingAfterDrop.set(true);
			} else if (status != Rs2LoginStatus.LOGGED_IN || watchingAfterDrop.get()) {
				ConfigProfile active = activeProfile();
				if (expectedProfileId.get() != (active == null ? -1 : active.getId())) {
					outcome.set(PROFILE_CHANGED);
					return true;
				}
			}

			if (LoginLockout.isLockoutLoginIndex(snapshot.getLoginIndex())) {
				outcome.set(LoginResult.fail("Login failed: " + describe(snapshot),
					withStatus(snapshot, Rs2LoginStatus.TOO_MANY_ATTEMPTS)));
				return true;
			}
			if (status == Rs2LoginStatus.CONNECTING_TO_SERVER) {
				sawProgress.set(true);
				loggedInSince.set(null);
				return false;
			}
			if (status == Rs2LoginStatus.LOGGED_IN) {
				sawProgress.set(true);
				Long stableSince = loggedInSince.updateAndGet(value ->
					value == null ? System.nanoTime() : value);
				if (System.nanoTime() - stableSince >= TimeUnit.MILLISECONDS.toNanos(LOGIN_STABILIZATION_MS)) {
					outcome.set(LoginResult.ok("Login successful", snapshot));
					return true;
				}
				return false;
			}

			loggedInSince.set(null);
			if (status.isTerminal()
				&& (sawProgress.get()
					|| !sameResponse(initialSnapshot, snapshot)
					|| System.nanoTime() - startedAt >= TimeUnit.MILLISECONDS.toNanos(REPEATED_RESPONSE_GRACE_MS))) {
				outcome.set(LoginResult.fail("Login failed: " + describe(snapshot), snapshot));
				return true;
			}
			return false;
		}, timeoutSeconds * 1000);

		LoginResult result = outcome.get();
		if (result != null) {
			return result;
		}
		if (Thread.currentThread().isInterrupted()) {
			return LoginResult.fail("Login interrupted", withStatus(latest.get(), Rs2LoginStatus.FAILED_TO_LOGIN));
		}
		return LoginResult.fail(
			"Login timed out after " + timeoutSeconds + "s",
			withStatus(latest.get(), Rs2LoginStatus.CONNECTION_TIMED_OUT));
	}

	/** Observe a submitted login on the HTTP worker, independently of script pauses and input ownership. */
	boolean sleepUntil(BooleanSupplier condition, int timeoutMillis) {
		if (client != null && client.isClientThread()) {
			throw new IllegalStateException("Login result observation must run off the client thread");
		}
		long startedAt = System.nanoTime();
		long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
		CountDownLatch delay = new CountDownLatch(1);
		while (!Thread.currentThread().isInterrupted()) {
			long remainingNanos = timeoutNanos - (System.nanoTime() - startedAt);
			if (remainingNanos <= 0) {
				return false;
			}
			if (condition.getAsBoolean()) {
				return true;
			}
			remainingNanos = timeoutNanos - (System.nanoTime() - startedAt);
			if (remainingNanos <= 0) {
				return false;
			}
			try {
				delay.await(Math.min(OBSERVATION_POLL_NANOS, remainingNanos), TimeUnit.NANOSECONDS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	private LoginResponseSnapshot getLoginSnapshot() {
		try {
			return loginSnapshotSupplier.get();
		} catch (RuntimeException e) {
			log.debug("Failed to capture detailed login status", e);
			return Rs2LoginResponse.classifySnapshot(
				GameState.UNKNOWN, -1, java.util.Collections.emptyList(), false, "unavailable");
		}
	}

	private static boolean sameResponse(LoginResponseSnapshot first, LoginResponseSnapshot second) {
		return first.getStatus() == second.getStatus()
			&& first.getResponseText().equals(second.getResponseText());
	}

	private static LoginResponseSnapshot withStatus(
		LoginResponseSnapshot snapshot,
		Rs2LoginStatus status) {
		return withStatus(snapshot, status, snapshot.getLoginIndex());
	}

	private static LoginResponseSnapshot withStatus(
		LoginResponseSnapshot snapshot,
		Rs2LoginStatus status,
		int loginIndex) {
		return new LoginResponseSnapshot(
			status,
			snapshot.getGameState(),
			loginIndex,
			snapshot.getResponseLines(),
			Rs2LoginStatusSource.FALLBACK,
			Instant.now(),
			snapshot.isResponseTextAvailable(),
			snapshot.getReflectionMappingVersion());
	}

	private static String describe(LoginResponseSnapshot snapshot) {
		return snapshot.hasResponseText() ? snapshot.getResponseText() : snapshot.getStatus().name();
	}

	private static void putDetailedStatus(Map<String, Object> result, LoginResponseSnapshot snapshot) {
		result.put("loginStatus", snapshot.getStatus().name());
		result.put("loginStatusSeverity", snapshot.getStatus().getSeverity());
		result.put("loginStatusSource", snapshot.getSource().name());
		result.put("loginResponseMappingVersion", snapshot.getReflectionMappingVersion());
		result.put("responseTextAvailable", snapshot.isResponseTextAvailable());
		if (snapshot.getLoginIndex() >= 0) {
			result.put("loginIndex", snapshot.getLoginIndex());
		}
		if (snapshot.hasResponseText()) {
			result.put("loginResponseLines", snapshot.getResponseLines());
		}
		if (snapshot.getStatus().isTerminal()) {
			result.put("loginError", describe(snapshot));
		}
	}

	static final LoginResult PROFILE_CHANGED = LoginResult.fail("The active profile changed", null);

	static class LoginResult {
		final boolean success;
		final String message;
		final LoginResponseSnapshot snapshot;

		LoginResult(boolean success, String message, LoginResponseSnapshot snapshot) {
			this.success = success;
			this.message = message;
			this.snapshot = snapshot;
		}

		static LoginResult ok(String message, LoginResponseSnapshot snapshot) {
			return new LoginResult(true, message, snapshot);
		}

		static LoginResult fail(String message, LoginResponseSnapshot snapshot) {
			return new LoginResult(false, message, snapshot);
		}
	}
}
