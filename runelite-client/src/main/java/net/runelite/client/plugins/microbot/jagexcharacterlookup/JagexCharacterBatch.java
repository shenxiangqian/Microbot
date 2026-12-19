package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.microbot.accountselector.AutoLoginSuppressionRequest;
import net.runelite.client.plugins.microbot.util.events.WelcomeScreenDismiss;
import net.runelite.client.plugins.microbot.util.player.Rs2Player;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;

/** A one-shot batch advanced by background ticks, including observed logout between accounts. */
final class JagexCharacterBatch implements Runnable
{
	private enum State { START, LOOKUP, LOGIN, LOGOUT, WAIT_SCREEN, DONE }
	private static final long LOGOUT_TIMEOUT_MS = 20_000;
	private static final long NEXT_TIMEOUT_MS = 20_000;
	private static final long FAILURE_SETTLE_MS = 5_000;
	private static final String PREFIX = "[批量登录] ";
	private final Client client;
	private final ClientThread clientThread;
	private final EventBus events;
	private final JagexAuthClient authClient;
	private final BooleanSupplier cancelled;
	private final Consumer<String> output;
	private final Runnable onFinished;
	private final LongSupplier clock;
	private final Deque<Row> rows = new ArrayDeque<>();
	private final Map<String, Optional<Account[]>> sessions = new HashMap<>();
	private final int total;
	private volatile State state = State.START;
	private Row current;
	private JagexCharacterLogin login;
	private String targetName;
	private long targetHash;
	private long deadline;
	private long nextLogoutAt;
	private long screenReadyAt;
	private int successes;
	private int failures;

	JagexCharacterBatch(Client client, ClientThread clientThread, EventBus events, JagexAuthClient authClient,
		String input, BooleanSupplier cancelled, Consumer<String> output, Runnable onFinished)
	{
		this(client, clientThread, events, authClient, input, cancelled, output, onFinished, System::currentTimeMillis);
	}

	JagexCharacterBatch(Client client, ClientThread clientThread, EventBus events, JagexAuthClient authClient,
		String input, BooleanSupplier cancelled, Consumer<String> output, Runnable onFinished, LongSupplier clock)
	{
		this.client = client;
		this.clientThread = clientThread;
		this.events = events;
		this.authClient = authClient;
		this.cancelled = cancelled;
		this.output = output;
		this.onFinished = onFinished;
		this.clock = clock;
		String[] lines = (input == null ? "" : input).split("\\R", -1);
		for (int index = 0; index < lines.length; index++)
		{
			if (!lines[index].isBlank()) rows.addLast(new Row(index + 1, lines[index]));
		}
		total = rows.size();
	}

	@Override
	public void run()
	{
		if (state == State.DONE) return;
		if (isCancelled())
		{
			complete(null);
			return;
		}
		try
		{
			switch (state)
			{
				case START: start(); break;
				case LOOKUP: lookupNext(); break;
				case LOGIN: observeLogin(); break;
				case LOGOUT: logout(); break;
				case WAIT_SCREEN: awaitNext(); break;
				default: break;
			}
		}
		catch (RuntimeException ex)
		{
			complete("流程异常，停止本轮测试");
		}
	}

	private void start()
	{
		if (total == 0)
		{
			complete("账号列表为空");
			return;
		}
		Snapshot snapshot = snapshot();
		if (snapshot == null || snapshot.gameState != GameState.LOGIN_SCREEN || LoginManager.isLoginAttemptActive())
		{
			complete("请先退出到登录界面，并等待当前登录结束，再重新启用插件");
			return;
		}
		emit("开始：共" + total + "条，固定世界 361；每个成功账号退出后继续");
		holdLoginScreen();
		state = State.LOOKUP;
	}

	private void lookupNext()
	{
		if (rows.isEmpty())
		{
			complete("列表测试完成");
			return;
		}
		current = rows.removeFirst();
		login = null;
		targetName = null;
		emit(label() + "开始测试（" + (total - rows.size()) + "/" + total + "）");
		new JagexCharacterLookupTask(authClient, current.text, this::isCancelled, this::emitRaw,
			(sessionId, characterId, displayName) ->
			{
				targetName = displayName;
				login = new JagexCharacterLogin(client, clientThread, events, sessionId, characterId, displayName,
					this::isCancelled, message -> emitRaw(PREFIX + label() + message), () -> {}, clock);
			}, current.number - 1, sessions).run();
		current = new Row(current.number, "");
		if (isCancelled()) complete(null);
		else if (login == null)
		{
			failures++;
			state = State.LOOKUP;
		}
		else state = State.LOGIN;
	}

	private void observeLogin()
	{
		login.run();
		JagexCharacterLogin.Result result = login.result();
		if (result == null) return;
		switch (result)
		{
			case SUCCESS:
				Snapshot snapshot = snapshot();
				if (snapshot == null || !matches(snapshot))
				{
					complete(label() + "登录后状态变化，停止本轮测试");
					return;
				}
				successes++;
				targetHash = snapshot.accountHash;
				deadline = clock.getAsLong() + LOGOUT_TIMEOUT_MS;
				nextLogoutAt = 0;
				emit(label() + "登录验证成功，正在退出");
				state = State.LOGOUT;
				break;
			case FAILED:
				failures++;
				deadline = clock.getAsLong() + NEXT_TIMEOUT_MS;
				screenReadyAt = 0;
				state = State.WAIT_SCREEN;
				break;
			case LOCKED_OUT:
				failures++;
				complete(label() + "触发登录限流，停止本轮测试");
				break;
			case CANCELLED: complete(null); break;
			default: complete(label() + "登录未得到可继续的结果，停止本轮测试"); break;
		}
	}

	private void logout()
	{
		Snapshot snapshot = snapshot();
		if (snapshot == null)
		{
			complete(label() + "无法读取退出状态，停止本轮测试");
			return;
		}
		if (snapshot.gameState == GameState.LOGIN_SCREEN && !LoginManager.isLoginAttemptActive())
		{
			holdLoginScreen();
			emit(label() + "已确认退出");
			login = null;
			state = State.LOOKUP;
			return;
		}
		if (clock.getAsLong() >= deadline)
		{
			complete(label() + "退出超时，停止本轮测试");
			return;
		}
		if (snapshot.gameState != GameState.LOGGED_IN) return;
		if (!matches(snapshot) || (targetHash != -1 && snapshot.accountHash != targetHash))
		{
			complete(label() + "当前账号已变化，停止退出和后续测试");
			return;
		}
		if (!snapshot.playerReady || snapshot.welcomeVisible || LoginManager.inputHeld()
			|| clock.getAsLong() < nextLogoutAt || isCancelled()) return;
		nextLogoutAt = clock.getAsLong() + 1_000;
		// Requested input is not logout confirmation; the next tick reads the real game state.
		Rs2Player.logoutWithoutAutoLoginStep();
	}

	private void awaitNext()
	{
		Snapshot snapshot = snapshot();
		if (snapshot == null || snapshot.gameState == GameState.LOGIN_SCREEN_AUTHENTICATOR
			|| snapshot.gameState == GameState.LOGGED_IN)
		{
			complete(label() + "登录状态需要人工处理，停止本轮测试");
			return;
		}
		if (clock.getAsLong() >= deadline)
		{
			complete(label() + "未恢复到空闲登录界面，停止本轮测试");
			return;
		}
		if (snapshot.gameState != GameState.LOGIN_SCREEN || LoginManager.isLoginAttemptActive())
		{
			screenReadyAt = 0;
			return;
		}
		holdLoginScreen();
		if (screenReadyAt == 0) screenReadyAt = clock.getAsLong() + FAILURE_SETTLE_MS;
		// Let the previous request's late authentication callback window close before changing accounts.
		if (clock.getAsLong() > screenReadyAt)
		{
			login = null;
			state = State.LOOKUP;
		}
	}

	private boolean matches(Snapshot snapshot)
	{
		return snapshot.gameState == GameState.LOGGED_IN && snapshot.world == JagexCharacterLogin.WORLD
			&& snapshot.playerName != null && targetName != null
			&& snapshot.playerName.replace('\u00a0', ' ').equalsIgnoreCase(targetName.replace('\u00a0', ' '));
	}

	private Snapshot snapshot()
	{
		return clientThread.runOnClientThreadOptional(() ->
		{
			Player player = client.getLocalPlayer();
			return new Snapshot(client.getGameState(), client.getWorld(), client.getAccountHash(),
				player == null ? null : player.getName(), player != null && player.getWorldLocation() != null,
				WelcomeScreenDismiss.isVisible(client));
		}, 2_000).orElse(null);
	}

	private void holdLoginScreen()
	{
		clientThread.runOnClientThreadOptional(() ->
		{
			if (!isCancelled() && client.getGameState() == GameState.LOGIN_SCREEN)
				events.post(AutoLoginSuppressionRequest.loggedOut());
			return true;
		}, 2_000);
	}

	private boolean isCancelled()
	{
		return state == State.DONE || Thread.currentThread().isInterrupted() || cancelled.getAsBoolean();
	}

	private String label() { return current == null ? "" : "第" + current.number + "行："; }
	private void emit(String message) { emitRaw(PREFIX + message); }
	private void emitRaw(String message) { if (!isCancelled()) output.accept(message); }

	private void complete(String reason)
	{
		try
		{
			if (reason != null) emit(reason + "；汇总：成功" + successes + "，失败" + failures
				+ "，未完成" + (total - successes - failures));
		}
		finally
		{
			state = State.DONE;
			rows.clear();
			sessions.clear();
			current = null;
			login = null;
			onFinished.run();
		}
	}

	private static final class Row
	{
		private final int number;
		private final String text;
		private Row(int number, String text) { this.number = number; this.text = text; }
	}

	private static final class Snapshot
	{
		private final GameState gameState;
		private final int world;
		private final long accountHash;
		private final String playerName;
		private final boolean playerReady;
		private final boolean welcomeVisible;
		private Snapshot(GameState gameState, int world, long accountHash, String playerName,
			boolean playerReady, boolean welcomeVisible)
		{
			this.gameState = gameState;
			this.world = world;
			this.accountHash = accountHash;
			this.playerName = playerName;
			this.playerReady = playerReady;
			this.welcomeVisible = welcomeVisible;
		}
	}
}
