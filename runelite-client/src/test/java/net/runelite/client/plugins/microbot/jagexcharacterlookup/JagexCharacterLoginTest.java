package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.microbot.accountselector.AutoLoginSuppressionRequest;
import net.runelite.client.plugins.microbot.util.security.LoginLatch;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.plugins.microbot.util.security.LoginOutcome;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JagexCharacterLoginTest
{
	private static final String SESSION = "private-test-session";
	private static final String CHARACTER_ID = "42";
	private static final String NAME = "Test Character";
	private Client client;
	private ClientThread clientThread;
	private EventBus events;
	private MockedStatic<LoginManager> manager;
	private final AtomicLong clock = new AtomicLong(1_000);
	private final AtomicBoolean cancelled = new AtomicBoolean();
	private final AtomicInteger completions = new AtomicInteger();
	private final List<String> output = new ArrayList<>();
	private JagexCharacterLogin login;

	@Before
	public void setUp()
	{
		LoginLatch.clear(NAME);
		client = mock(Client.class);
		clientThread = mock(ClientThread.class);
		events = mock(EventBus.class);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getWorld()).thenReturn(301);
		when(client.getLoginIndex()).thenReturn(10);
		when(clientThread.runOnClientThreadOptional(any(), anyLong())).thenAnswer(invocation ->
			Optional.ofNullable(((Callable<?>) invocation.getArgument(0)).call()));
		manager = mockStatic(LoginManager.class);
		manager.when(() -> LoginManager.loginJagexAccount(eq(SESSION), eq(CHARACTER_ID), eq(NAME),
			eq(361), any(BooleanSupplier.class))).thenReturn(true);
		login = new JagexCharacterLogin(client, clientThread, events, SESSION, CHARACTER_ID, NAME,
			cancelled::get, output::add, completions::incrementAndGet, clock::get);
	}

	@After
	public void tearDown()
	{
		manager.close();
		LoginLatch.clear(NAME);
	}

	@Test
	public void submitsExplicitCredentialsOnlyToWorld361WithoutClaimingSuccess()
	{
		login.run();

		manager.verify(() -> LoginManager.loginJagexAccount(eq(SESSION), eq(CHARACTER_ID), eq(NAME),
			eq(361), any(BooleanSupplier.class)), times(1));
		verify(events).post(any(AutoLoginSuppressionRequest.class));
		assertContains("已提交登录");
		assertNoSuccess();
		assertEquals(0, completions.get());
		assertNull(login.loginIndex());
		assertEquals("登录中", login.status());
		assertFalse(String.join("\n", output).contains(SESSION));
	}

	@Test
	public void confirmsActualWorldAndCharacterBeforeReportingSuccess()
	{
		login.run();
		loggedIn(361, "test\u00a0character");
		login.run();
		login.run();

		assertContains("登录成功，世界 361，角色名 = Test Character");
		assertEquals(1, completions.get());
		verifySingleSubmission();
	}

	@Test
	public void alreadyOnlineDoesNotSubmitOrReportSuccess()
	{
		loggedIn(361, NAME);

		login.run();

		assertContains("当前已在线");
		assertNoSuccess();
		assertEquals(1, completions.get());
		verifyNoSubmission();
		assertNull(login.loginIndex());
	}

	@Test
	public void waitsForExistingLoginAndHumanInputToRelease()
	{
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(true);
		login.run();
		verifyNoSubmission();
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(false);
		manager.when(LoginManager::inputHeld).thenReturn(true);
		login.run();
		verifyNoSubmission();
		manager.when(LoginManager::inputHeld).thenReturn(false);
		login.run();

		assertEquals(1, output.stream().filter(message -> message.contains("等待登录界面及空闲输入")).count());
		verifySingleSubmission();
	}

	@Test
	public void cancellationBeforeStartingHasNoSideEffectsOrLog()
	{
		cancelled.set(true);

		login.run();
		login.run();

		verifyNoSubmission();
		verify(events, never()).post(any());
		assertTrue(output.isEmpty());
		assertEquals(1, completions.get());
		assertNull(login.loginIndex());
		assertEquals("已停止", login.status());
	}

	@Test
	public void cancellationAfterSubmissionDiscardsLateLoginResult()
	{
		login.run();
		cancelled.set(true);
		loggedIn(361, NAME);

		login.run();

		assertNoSuccess();
		assertEquals(1, completions.get());
		verifySingleSubmission();
	}

	@Test
	public void loginTimeoutEndsTheAttemptWithoutSubmittingAgain()
	{
		login.run();
		when(client.getGameState()).thenReturn(GameState.LOGGING_IN);
		clock.addAndGet(45_000);

		login.run();
		login.run();

		assertContains("等待登录结果超时");
		assertNoSuccess();
		assertEquals(1, completions.get());
		verifySingleSubmission();
	}

	@Test
	public void readinessTimeoutDoesNotSendCredentials()
	{
		manager.when(LoginManager::inputHeld).thenReturn(true);
		login.run();
		clock.addAndGet(15_000);

		login.run();

		assertContains("等待登录界面或输入释放超时");
		assertEquals(1, completions.get());
		verifyNoSubmission();
		assertNull(login.loginIndex());
	}

	@Test
	public void wrongWorldIsNeverAcceptedAsSuccessful()
	{
		login.run();
		loggedIn(362, NAME);

		login.run();

		assertContains("登录后世界不是 361");
		assertNoSuccess();
		assertEquals(1, completions.get());
	}

	@Test
	public void wrongCharacterIsNeverAcceptedAsSuccessful()
	{
		login.run();
		loggedIn(361, "Other Character");

		login.run();

		assertContains("登录后角色与输入账号不一致");
		assertNoSuccess();
		assertEquals(1, completions.get());
		assertNull(login.loginIndex());
	}

	@Test
	public void waitsForPlayerToExistAfterLoggedIn()
	{
		login.run();
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getWorld()).thenReturn(361);
		login.run();
		assertNoSuccess();
		assertEquals(0, completions.get());
		loggedIn(361, NAME);

		login.run();

		assertContains("登录成功");
		assertEquals(1, completions.get());
	}

	@Test
	public void failedLoginScreenEndsTheAttempt()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(3);

		login.run();

		assertContains("登录失败：BAD_CREDENTIALS");
		assertNoSuccess();
		assertEquals(1, completions.get());
		verifySingleSubmission();
		assertEquals(Integer.valueOf(3), login.loginIndex());
		assertEquals("登录凭据未通过验证", login.status());
	}

	@Test
	public void expiredSessionLatchEndsTheAttempt()
	{
		login.run();
		LoginLatch.set(NAME, LoginOutcome.SESSION_EXPIRED);

		login.run();

		assertContains("登录失败：SESSION_EXPIRED");
		assertNoSuccess();
		assertEquals(1, completions.get());
	}

	@Test
	public void authenticationFailureIncludesHttpAndGameState()
	{
		login.run();
		manager.when(() -> LoginManager.authenticationStatus(NAME)).thenReturn(OptionalInt.of(401));
		LoginLatch.set(NAME, LoginOutcome.SESSION_EXPIRED);
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);

		login.run();

		assertContains("HTTP 401");
		assertContains("登录会话失效");
		assertContains("gameState=LOGIN_SCREEN，loginIndex=9");
		assertFalse(String.join("\n", output).contains(SESSION));
		assertEquals(1, completions.get());
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertTrue(login.status().contains("登录会话失效"));
		assertTrue(login.status().contains("HTTP 401"));
		assertEquals(JagexCharacterLogin.Result.FAILED, login.result());
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void reportsNonTerminalHttpErrorOnceAndIncludesItAtTimeout()
	{
		login.run();
		manager.when(() -> LoginManager.authenticationStatus(NAME)).thenReturn(OptionalInt.of(403));
		login.run();
		login.run();

		assertEquals(1, output.stream().filter(message -> message.contains("认证接口返回 HTTP 403")).count());
		assertEquals(0, completions.get());
		clock.addAndGet(45_000);
		login.run();

		assertContains("等待登录结果超时；HTTP 403");
		assertEquals(1, completions.get());
		verifySingleSubmission();
		assertTrue(login.status().contains("HTTP 403"));
		assertFalse(login.status().contains("封停"));
	}

	@Test
	public void gameOnlyFailureStillIncludesChineseReasonAndIndex()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(34);

		login.run();

		assertContains("该角色不能进入会员世界");
		assertContains("loginIndex=34");
		assertFalse(String.join("\n", output).contains("HTTP"));
		assertNoSuccess();
	}

	@Test
	public void retryScreen9ClassifiesNormalAccountWithoutClaimingWorldEntry()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);

		login.run();
		login.run();

		assertContains("账号正常：loginIndex=9");
		assertContains("世界 361 总技能 2000 门槛规则");
		assertContains("继续下一条");
		assertEquals(JagexCharacterLogin.Result.NORMAL, login.result());
		assertEquals("正常", login.status());
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals(1, completions.get());
		assertNoSuccess();
		verifySingleSubmission();
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), times(1));

		when(client.getLoginIndex()).thenReturn(10);
		login.run();
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals("正常", login.status());
		assertEquals(1, completions.get());
	}

	@Test
	public void retryScreen9IsHandledEvenOnTheTimeoutBoundary()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);
		clock.addAndGet(45_000);

		login.run();

		assertEquals(JagexCharacterLogin.Result.NORMAL, login.result());
		assertFalse(String.join("", output).contains("等待登录结果超时"));
		assertContains("loginIndex=9");
		assertEquals("正常", login.status());
		assertEquals(Integer.valueOf(9), login.loginIndex());
	}

	@Test
	public void index9IsNotAnAnswerBeforeSubmissionOrWhileConnecting()
	{
		when(client.getLoginIndex()).thenReturn(9);
		login.run();
		assertNull(login.result());
		assertNull(login.loginIndex());
		assertFalse("正常".equals(login.status()));
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
		when(client.getGameState()).thenReturn(GameState.LOGGING_IN);

		login.run();

		assertNull(login.result());
		assertEquals(0, completions.get());
		assertFalse("正常".equals(login.status()));
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void retryScreen9CannotFinishAnUnacknowledgedLoginTurn()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		login.run();
		assertNull(login.result());
		assertFalse("正常".equals(login.status()));
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);

		login.run();

		assertEquals(JagexCharacterLogin.Result.NORMAL, login.result());
		assertEquals("正常", login.status());
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals(1, completions.get());
	}

	@Test
	public void index9DoesNotOverrideAuthenticationRateLimiting()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);
		manager.when(() -> LoginManager.authenticationStatus(NAME)).thenReturn(OptionalInt.of(429));

		login.run();

		assertEquals(JagexCharacterLogin.Result.LOCKED_OUT, login.result());
		assertTrue(login.status().contains("登录限流"));
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals(1, completions.get());
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void index9DoesNotOverrideAnExplicitRestrictedAccountOutcome()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);
		LoginLatch.set(NAME, LoginOutcome.BANNED);

		login.run();

		assertEquals(JagexCharacterLogin.Result.FAILED, login.result());
		assertEquals("封停", login.status());
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals(1, completions.get());
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void index9OnAuthenticatorScreenStillRequiresAuthentication()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN_AUTHENTICATOR);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);

		login.run();

		assertEquals(JagexCharacterLogin.Result.FAILED, login.result());
		assertEquals("需要身份验证器", login.status());
		assertEquals(Integer.valueOf(9), login.loginIndex());
		assertEquals(1, completions.get());
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void cancelledIndex9DoesNotClassifyTheAccountAsNormal()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME)).thenReturn(true);
		cancelled.set(true);

		login.run();

		assertEquals(JagexCharacterLogin.Result.CANCELLED, login.result());
		assertEquals("已停止", login.status());
		assertNull(login.loginIndex());
		assertEquals(1, completions.get());
		manager.verify(() -> LoginManager.completeExplicitLoginOnRetryScreen(NAME), never());
	}

	@Test
	public void successfulLoginKeepsRealZeroAfterClientReturnsToLoginScreen()
	{
		login.run();
		assertNull(login.loginIndex());
		loggedIn(361, NAME);
		when(client.getLoginIndex()).thenReturn(0);
		login.run();
		assertEquals(JagexCharacterLogin.Result.SUCCESS, login.result());
		assertEquals("正常", login.status());
		assertEquals(Integer.valueOf(0), login.loginIndex());

		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getLoginIndex()).thenReturn(10);
		login.run();
		assertEquals(Integer.valueOf(0), login.loginIndex());
		assertEquals("正常", login.status());
	}

	@Test
	public void failuresKeepTheirOwnIndexAcrossLaterClientChanges()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(14);
		login.run();
		assertEquals(JagexCharacterLogin.Result.FAILED, login.result());
		assertEquals(Integer.valueOf(14), login.loginIndex());
		assertEquals("封停", login.status());

		when(client.getLoginIndex()).thenReturn(3);
		login.run();
		assertEquals(Integer.valueOf(14), login.loginIndex());
		assertEquals(1, completions.get());
	}

	@Test
	public void rejectedSubmissionHasNoObservedIndex()
	{
		manager.when(() -> LoginManager.loginJagexAccount(eq(SESSION), eq(CHARACTER_ID), eq(NAME),
			eq(361), any(BooleanSupplier.class))).thenReturn(false);
		login.run();
		assertEquals(JagexCharacterLogin.Result.STOPPED, login.result());
		assertNull(login.loginIndex());
		assertTrue(login.status().contains("未提交登录"));
	}

	@Test
	public void submissionErrorDoesNotLeakExceptionOrCredentials()
	{
		manager.when(() -> LoginManager.loginJagexAccount(eq(SESSION), eq(CHARACTER_ID), eq(NAME),
			eq(361), any(BooleanSupplier.class)))
			.thenThrow(new IllegalStateException("private exception " + SESSION));

		login.run();

		assertContains("登录流程异常");
		assertFalse(String.join("\n", output).contains(SESSION));
		assertFalse(String.join("\n", output).contains("private exception"));
		assertNoSuccess();
		assertEquals(1, completions.get());
	}

	@Test
	public void bannedIndexUsesOneFilterResultEvenWhenHttpDetailsExist()
	{
		login.run();
		when(client.getLoginIndex()).thenReturn(14);
		manager.when(() -> LoginManager.authenticationStatus(NAME)).thenReturn(OptionalInt.of(403));

		login.run();

		assertEquals(JagexCharacterLogin.Result.FAILED, login.result());
		assertEquals("封停", login.status());
		assertEquals(Integer.valueOf(14), login.loginIndex());
		assertContains("HTTP 403");
		assertEquals(1, completions.get());
	}

	@Test
	public void bannedIndexBeforeSubmissionDoesNotProduceATerminalAccountResult()
	{
		when(client.getLoginIndex()).thenReturn(14);

		login.run();

		assertNull(login.result());
		assertNull(login.loginIndex());
		assertFalse(login.status().contains("封停"));
	}

	private void loggedIn(int world, String name)
	{
		Player player = mock(Player.class);
		when(player.getName()).thenReturn(name);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getWorld()).thenReturn(world);
		when(client.getLocalPlayer()).thenReturn(player);
	}

	private void verifyNoSubmission()
	{
		manager.verify(() -> LoginManager.loginJagexAccount(anyString(), anyString(), anyString(),
			eq(361), any(BooleanSupplier.class)), never());
	}

	private void verifySingleSubmission()
	{
		manager.verify(() -> LoginManager.loginJagexAccount(eq(SESSION), eq(CHARACTER_ID), eq(NAME),
			eq(361), any(BooleanSupplier.class)), times(1));
	}

	private void assertContains(String text)
	{
		assertTrue("Missing expected result: " + text, output.stream().anyMatch(message -> message.contains(text)));
	}

	private void assertNoSuccess()
	{
		assertFalse(output.stream().anyMatch(message -> message.contains("登录成功")));
	}
}
