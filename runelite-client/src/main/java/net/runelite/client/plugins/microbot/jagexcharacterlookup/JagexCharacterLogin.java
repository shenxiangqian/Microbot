package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.microbot.accountselector.AutoLoginSuppressionRequest;
import net.runelite.client.plugins.microbot.util.security.LoginIndex;
import net.runelite.client.plugins.microbot.util.security.LoginLatch;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.plugins.microbot.util.security.LoginOutcome;

/** One login, observed on background ticks; no account rotation or profile changes. */
final class JagexCharacterLogin implements Runnable
{
	enum Result { SUCCESS, NORMAL, FAILED, LOCKED_OUT, STOPPED, CANCELLED }

	static final int WORLD = 361;
	private static final long READY_TIMEOUT_MS = 15_000;
	private static final long LOGIN_TIMEOUT_MS = 45_000;
	private static final String PREFIX = "[角色登录] ";
	private final Client client;
	private final ClientThread clientThread;
	private final EventBus events;
	private String sessionId;
	private String characterId;
	private final String displayName;
	private final BooleanSupplier cancelled;
	private final Consumer<String> output;
	private final Runnable onFinished;
	private final LongSupplier clock;
	private long deadline;
	private boolean submitted;
	private boolean waitingLogged;
	private boolean latchCleared;
	private int lastAuthenticationStatus;
	private volatile boolean finished;
	private volatile Result result;
	private volatile Integer loginIndex;
	private volatile String status = "等待登录";

	Result result()
	{
		return result;
	}

	Integer loginIndex()
	{
		return loginIndex;
	}

	String status()
	{
		return status;
	}

	JagexCharacterLogin(Client client, ClientThread clientThread, EventBus events,
		String sessionId, String characterId, String displayName, BooleanSupplier cancelled,
		Consumer<String> output, Runnable onFinished)
	{
		this(client, clientThread, events, sessionId, characterId, displayName,
			cancelled, output, onFinished, System::currentTimeMillis);
	}

	JagexCharacterLogin(Client client, ClientThread clientThread, EventBus events,
		String sessionId, String characterId, String displayName, BooleanSupplier cancelled,
		Consumer<String> output, Runnable onFinished, LongSupplier clock)
	{
		this.client = client;
		this.clientThread = clientThread;
		this.events = events;
		this.sessionId = sessionId;
		this.characterId = characterId;
		this.displayName = displayName;
		this.cancelled = cancelled;
		this.output = output;
		this.onFinished = onFinished;
		this.clock = clock;
		deadline = clock.getAsLong() + READY_TIMEOUT_MS;
	}

	@Override
	public void run()
	{
		if (finished)
		{
			return;
		}
		if (isCancelled())
		{
			finish(null, Result.CANCELLED);
			return;
		}
		try
		{
			Snapshot state = snapshot();
			if (isCancelled())
			{
				finish(null, Result.CANCELLED);
				return;
			}
			if (state == null)
			{
				finish("无法读取客户端状态，本轮结束");
				return;
			}
			if (submitted)
			{
				// The snapshot predating submission belongs to the previous login screen.
				// Only a later observation may be attributed to this explicit attempt.
				if (state.gameState == GameState.LOGGED_IN && state.playerName != null
					&& !sameName(state.playerName, displayName))
				{
					loginIndex = null;
				}
				else if (state.gameState != GameState.LOGGED_IN
					|| (state.playerName != null && sameName(state.playerName, displayName)))
				{
					loginIndex = state.loginIndex;
				}
				observeResult(state);
				if (finished) return;
			}
			if (clock.getAsLong() >= deadline)
			{
				finish(submitted ? "等待登录结果超时" + authenticationDetail()
					+ "；gameState=" + state.gameState + "，loginIndex=" + state.loginIndex + "，本轮结束"
					: "等待登录界面或输入释放超时，本轮结束", Result.STOPPED,
					submitted ? "等待登录结果超时" + authenticationDetail() : "等待登录界面或输入释放超时");
				return;
			}
			if (!submitted)
			{
				trySubmit(state);
			}
		}
		catch (RuntimeException ex)
		{
			// Never include exception text, credentials, or server responses in the log.
			finish("登录流程异常，本轮结束");
		}
	}

	private void trySubmit(Snapshot state)
	{
		if (state.gameState == GameState.LOGGED_IN)
		{
			finish("当前已在线，请先退出到登录界面，再重新启用插件");
			return;
		}
		if (state.gameState != GameState.LOGIN_SCREEN || LoginManager.isLoginAttemptActive()
			|| LoginManager.inputHeld())
		{
			if (!waitingLogged)
			{
				waitingLogged = true;
				status = "等待登录界面及空闲输入";
				emit("等待登录界面及空闲输入，目标世界 361");
			}
			return;
		}
		boolean ready = clientThread.runOnClientThreadOptional(() ->
		{
			if (isCancelled() || client.getGameState() != GameState.LOGIN_SCREEN)
			{
				return false;
			}
			events.post(AutoLoginSuppressionRequest.loggedOut());
			return true;
		}, 2_000).orElse(false);
		if (!ready || isCancelled())
		{
			return;
		}
		if (!latchCleared)
		{
			// Enabling the test is a manual retry, like pressing Load in the profile panel.
			LoginManager.clearLatch(displayName);
			latchCleared = true;
		}
		boolean accepted = LoginManager.loginJagexAccount(sessionId, characterId, displayName,
			WORLD, this::isCancelled);
		if (isCancelled())
		{
			finish(null, Result.CANCELLED);
			return;
		}
		if (!accepted)
		{
			LoginManager.Refusal refusal = LoginManager.lastRefusal();
			if (refusal == LoginManager.Refusal.INPUT_HELD || refusal == LoginManager.Refusal.THROTTLED
				|| refusal == LoginManager.Refusal.BUSY)
			{
				return;
			}
			finish("未提交登录：" + (refusal == null ? "客户端未就绪" : refusal.name())
				+ authenticationDetail() + "，本轮结束");
			return;
		}
		submitted = true;
		status = "登录中";
		deadline = clock.getAsLong() + LOGIN_TIMEOUT_MS;
		emit("已提交登录，目标世界 361；等待实际结果");
	}

	private void observeResult(Snapshot state)
	{
		if (state.gameState == GameState.LOGGED_IN)
		{
			if (state.world != WORLD)
			{
				finish("登录后世界不是 361，本轮结束");
			}
			else if (state.playerName != null)
			{
				boolean matched = sameName(state.playerName, displayName);
				if (!matched)
				{
					loginIndex = null;
				}
				finish(matched
					? "登录成功，世界 361，角色名 = " + cleanName(displayName)
					: "登录后角色与输入账号不一致，本轮结束", matched ? Result.SUCCESS : Result.STOPPED,
					matched ? "正常" : "登录后角色与输入账号不一致");
			}
			return;
		}
		OptionalInt status = LoginManager.authenticationStatus(displayName);
		if (status != null && status.isPresent() && status.getAsInt() != lastAuthenticationStatus)
		{
			lastAuthenticationStatus = status.getAsInt();
			this.status = "等待登录结果" + authenticationDetail();
			emit("认证接口返回 HTTP " + lastAuthenticationStatus + "：" + httpReason(lastAuthenticationStatus)
				+ "；gameState=" + state.gameState + "，loginIndex=" + state.loginIndex);
			if (lastAuthenticationStatus == 429)
			{
				finish("认证接口限流，停止本轮测试", Result.LOCKED_OUT, "登录限流" + authenticationDetail());
				return;
			}
		}
		Optional<LoginOutcome> failure = LoginLatch.get(displayName);
		if (failure.isPresent())
		{
			finish(failureMessage(failure.get(), state),
				failure.get() == LoginOutcome.LOCKED_OUT ? Result.LOCKED_OUT : Result.FAILED,
				outcomeStatus(failure.get()));
			return;
		}
		if (state.gameState == GameState.LOGIN_SCREEN && state.loginIndex == 9
			&& LoginManager.completeExplicitLoginOnRetryScreen(displayName))
		{
			finish("账号正常：loginIndex=9" + authenticationDetail()
				+ "（按世界 361 总技能 2000 门槛规则），本账号结束，继续下一条", Result.NORMAL, "正常");
			return;
		}
		LoginIndex index = LoginIndex.of(state.loginIndex);
		if (state.gameState == GameState.LOGIN_SCREEN_AUTHENTICATOR
			|| (state.gameState == GameState.LOGIN_SCREEN && index.isAnswer()))
		{
			LoginOutcome outcome = state.gameState == GameState.LOGIN_SCREEN_AUTHENTICATOR
				? LoginOutcome.AUTHENTICATOR_REQUIRED : index.outcome();
			finish(failureMessage(outcome, state),
				outcome == LoginOutcome.LOCKED_OUT ? Result.LOCKED_OUT : Result.FAILED,
				outcomeStatus(outcome));
		}
	}

	private String outcomeStatus(LoginOutcome outcome)
	{
		return outcome == LoginOutcome.BANNED ? "封停" : outcomeReason(outcome) + authenticationDetail();
	}

	private String failureMessage(LoginOutcome outcome, Snapshot state)
	{
		return "登录失败：" + outcome.name() + "（" + outcomeReason(outcome) + "）"
			+ authenticationDetail() + "；gameState=" + state.gameState
			+ "，loginIndex=" + state.loginIndex + "，本账号结束";
	}

	private String authenticationDetail()
	{
		OptionalInt status = LoginManager.authenticationStatus(displayName);
		int code = status != null && status.isPresent() ? status.getAsInt() : lastAuthenticationStatus;
		return code == 0 ? "" : "；HTTP " + code + "（" + httpReason(code) + "）";
	}

	private static String httpReason(int status)
	{
		switch (status)
		{
			case 400: return "认证请求参数被拒绝";
			case 401: return "认证未通过，会话可能已失效";
			case 403: return "认证请求被拒绝，状态码本身不能确定原因";
			case 429: return "认证请求过于频繁";
			default: return status >= 500 ? "认证服务暂时异常" : "认证接口返回错误";
		}
	}

	private static String outcomeReason(LoginOutcome outcome)
	{
		switch (outcome)
		{
			case SESSION_EXPIRED: return "登录会话失效";
			case BAD_CREDENTIALS: return "登录凭据未通过验证";
			case AUTHENTICATOR_REQUIRED: return "需要身份验证器";
			case BANNED: return "封停";
			case MEMBERS_WORLD: return "该角色不能进入会员世界";
			case DISCONNECTED: return "登录连接断开";
			case LOCKED_OUT: return "登录尝试过于频繁，正在冷却";
			default: return "登录失败";
		}
	}

	private Snapshot snapshot()
	{
		return clientThread.runOnClientThreadOptional(() ->
		{
			Player player = client.getLocalPlayer();
			return new Snapshot(client.getGameState(), client.getWorld(), client.getLoginIndex(),
				player == null ? null : player.getName());
		}, 2_000).orElse(null);
	}

	private boolean isCancelled()
	{
		return finished || Thread.currentThread().isInterrupted() || cancelled.getAsBoolean();
	}

	private void finish(String message)
	{
		finish(message, Result.STOPPED);
	}

	private void finish(String message, Result outcome)
	{
		finish(message, outcome, message == null ? "已停止" : message);
	}

	private void finish(String message, Result outcome, String displayStatus)
	{
		status = displayStatus;
		try
		{
			if (message != null)
			{
				emit(message);
			}
		}
		finally
		{
			finished = true;
			result = outcome;
			sessionId = null;
			characterId = null;
			onFinished.run();
		}
	}

	private void emit(String message)
	{
		if (!isCancelled())
		{
			output.accept(PREFIX + message);
		}
	}

	private static boolean sameName(String actual, String expected)
	{
		return actual.replace('\u00a0', ' ').equalsIgnoreCase(expected.replace('\u00a0', ' '));
	}

	private static String cleanName(String name)
	{
		return name.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ");
	}

	private static final class Snapshot
	{
		private final GameState gameState;
		private final int world;
		private final int loginIndex;
		private final String playerName;

		private Snapshot(GameState gameState, int world, int loginIndex, String playerName)
		{
			this.gameState = gameState;
			this.world = world;
			this.loginIndex = loginIndex;
			this.playerName = playerName;
		}
	}
}
