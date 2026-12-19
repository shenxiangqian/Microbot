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
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.microbot.util.player.Rs2Player;
import net.runelite.client.plugins.microbot.util.security.LoginLatch;
import net.runelite.client.plugins.microbot.util.security.LoginManager;
import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class JagexCharacterBatchTest
{
	private Client client;
	private ClientThread clientThread;
	private EventBus events;
	private JagexAuthClient authClient;
	private MockedStatic<LoginManager> manager;
	private MockedStatic<Rs2Player> player;
	private final AtomicBoolean cancelled = new AtomicBoolean();
	private final AtomicInteger completions = new AtomicInteger();
	private final AtomicLong clock = new AtomicLong(100_000);
	private final List<String> output = new ArrayList<>();
	private final List<JagexCharacterResult> results = new ArrayList<>();
	private JagexCharacterBatch batch;

	@Before
	public void setUp() throws Exception
	{
		LoginLatch.clear("First Character");
		LoginLatch.clear("Second Character");
		client = mock(Client.class);
		clientThread = mock(ClientThread.class);
		events = mock(EventBus.class);
		authClient = mock(JagexAuthClient.class);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getWorld()).thenReturn(361);
		when(client.getLoginIndex()).thenReturn(10);
		when(clientThread.runOnClientThreadOptional(any(), anyLong())).thenAnswer(invocation ->
			Optional.ofNullable(((Callable<?>) invocation.getArgument(0)).call()));
		when(authClient.getAccounts("session-a")).thenReturn(new Account[]{account(42, "First Character")});
		when(authClient.getAccounts("session-b")).thenReturn(new Account[]{account(7, "Second Character")});
		manager = mockStatic(LoginManager.class);
		manager.when(() -> LoginManager.loginJagexAccount(anyString(), anyString(), anyString(), eq(361),
			any(BooleanSupplier.class))).thenReturn(true);
		manager.when(() -> LoginManager.authenticationStatus(anyString())).thenReturn(OptionalInt.empty());
		player = mockStatic(Rs2Player.class);
		player.when(Rs2Player::logoutWithoutAutoLoginStep).thenReturn(Rs2Player.TerminalLogoutState.LOGOUT_REQUESTED);
	}

	@After
	public void tearDown()
	{
		player.close();
		manager.close();
		LoginLatch.clear("First Character");
		LoginLatch.clear("Second Character");
	}

	@Test
	public void logsOutEverySuccessfulAccountBeforeContinuingIncludingTheLast() throws Exception
	{
		create("账号甲----session-a----42\n\n账号乙\tsession-b\t7");
		ticks(3);
		verifySubmitted("session-a", "42", "First Character");
		loggedIn("First Character", 100);
		ticks(2);
		player.verify(Rs2Player::logoutWithoutAutoLoginStep);
		verify(authClient, never()).getAccounts("session-b");
		ticks(2);
		verify(authClient, never()).getAccounts("session-b");
		loginScreen();
		ticks(3);
		verifySubmitted("session-b", "7", "Second Character");
		loggedIn("Second Character", 200);
		ticks(2);
		assertEquals(0, completions.get());
		loginScreen();
		ticks(3);
		assertContains("列表测试完成；汇总：成功2，失败0，未完成0");
		assertEquals(1, completions.get());
		assertContains("第3行");
		assertNoCredentials();
	}

	@Test
	public void skipsInvalidRowsAndQueryFailuresWithOriginalLineNumbers() throws Exception
	{
		when(authClient.getAccounts("broken-session")).thenThrow(new java.io.IOException("private-error"));
		create("bad-format\n\n查询异常账号----broken-session----42\n账号甲----session-a----42");
		ticks(5);
		verifySubmitted("session-a", "42", "First Character");
		assertContains("第1行：格式错误");
		assertContains("第3行：查询失败");
		assertContains("第4行：开始测试");
		assertFalse(String.join("", output).contains("private-error"));
	}

	@Test
	public void sharesSessionLookupAcrossAccounts() throws Exception
	{
		when(authClient.getAccounts("session-a")).thenReturn(new Account[]{
			account(42, "First Character"), account(7, "Second Character")});
		create("账号甲----session-a----42\n账号乙----session-a----7");
		ticks(3);
		loggedIn("First Character", 100);
		ticks(1);
		loginScreen();
		ticks(3);
		verifySubmitted("session-a", "7", "Second Character");
		verify(authClient, times(1)).getAccounts("session-a");
	}

	@Test
	public void knownFailureWaitsForAnIdleLoginScreenThenContinues() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(3);
		ticks(1);
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(true);
		ticks(2);
		verify(authClient, never()).getAccounts("session-b");
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(false);
		ticks(1);
		clock.addAndGet(5_100);
		ticks(3);
		verifySubmitted("session-b", "7", "Second Character");
		player.verifyNoInteractions();
	}

	@Test
	public void cancelledBatchDoesNotLogOutOrTryAnotherAccount() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		loggedIn("First Character", 100);
		ticks(1);
		cancelled.set(true);
		ticks(3);
		player.verifyNoInteractions();
		verify(authClient, never()).getAccounts("session-b");
		assertEquals(1, completions.get());
	}

	@Test
	public void identityChangeBeforeLogoutStopsWithoutClicking() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		loggedIn("First Character", 100);
		ticks(1);
		loggedIn("Someone Else", 900);
		ticks(2);
		player.verifyNoInteractions();
		verify(authClient, never()).getAccounts("session-b");
		assertContains("当前账号已变化");
	}

	@Test
	public void reconnectingIsNotLogoutConfirmationAndTimesOut() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		loggedIn("First Character", 100);
		ticks(1);
		when(client.getGameState()).thenReturn(GameState.CONNECTION_LOST);
		ticks(2);
		verify(authClient, never()).getAccounts("session-b");
		clock.addAndGet(20_001);
		ticks(1);
		assertContains("退出超时");
		assertEquals(1, completions.get());
		player.verifyNoInteractions();
	}

	@Test
	public void inFlightLoginTimeoutStopsWithoutTryingNextCredentials() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		when(client.getGameState()).thenReturn(GameState.LOGGING_IN);
		clock.addAndGet(45_001);
		ticks(3);
		verify(authClient, never()).getAccounts("session-b");
		assertContains("登录未得到可继续的结果");
		assertContains("未完成2");
	}

	@Test
	public void retryScreen9CountsAsNormalAndTheNextAccountIsTested() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen("First Character")).thenReturn(true);
		batch.run();
		assertContains("loginIndex=9");
		assertEquals(0, completions.get());
		verifySubmitted("session-b", "7", "Second Character");
		loggedIn("Second Character", 200);
		ticks(2);
		loginScreen();
		ticks(2);

		assertContains("列表测试完成；汇总：成功2，失败0，未完成0");
		assertEquals("正常", finalResult(0).status);
		assertEquals(Integer.valueOf(9), finalResult(0).loginIndex);
		assertEquals("First Character", finalResult(0).displayName);
		assertEquals("Second Character", finalResult(1).displayName);
		assertEquals(1, completions.get());
		assertNoCredentials();
	}

	@Test
	public void authentication429StopsTheBatch() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		manager.when(() -> LoginManager.authenticationStatus("First Character")).thenReturn(OptionalInt.of(429));
		ticks(2);
		assertContains("触发登录限流");
		verify(authClient, never()).getAccounts("session-b");
		assertEquals(1, completions.get());
	}

	@Test
	public void startsOnlineWithoutTouchingTheExistingAccount() throws Exception
	{
		create("账号甲----session-a----42");
		loggedIn("Existing Character", 900);
		ticks(2);
		verify(authClient, never()).getAccounts(anyString());
		player.verifyNoInteractions();
		assertContains("请先退出到登录界面");
	}

	@Test
	public void logoutWaitsForWelcomeScreenToClose()
	{
		create("账号甲----session-a----42");
		ticks(3);
		loggedIn("First Character", 100);
		ticks(1);
		net.runelite.api.widgets.Widget welcome = mock(net.runelite.api.widgets.Widget.class);
		when(client.getWidget(net.runelite.api.gameval.InterfaceID.WelcomeScreen.PLAY)).thenReturn(welcome);
		ticks(2);
		player.verifyNoInteractions();
		when(welcome.isHidden()).thenReturn(true);
		ticks(1);
		player.verify(Rs2Player::logoutWithoutAutoLoginStep);
	}

	@Test
	public void resultsKeepEachAccountsLoginIndexAfterLogout() throws Exception
	{
		create("相同标签----session-a----42\n相同标签----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(0);
		loggedIn("First Character", 100);
		ticks(1);
		JagexCharacterResult first = finalResult(0);
		assertEquals(Integer.valueOf(0), first.loginIndex);
		assertEquals("正常", first.status);
		assertEquals("First Character", first.displayName);
		loginScreen();
		ticks(3);
		when(client.getLoginIndex()).thenReturn(14);
		ticks(1);
		JagexCharacterResult second = finalResult(1);
		assertEquals(Integer.valueOf(14), second.loginIndex);
		assertEquals("封停", second.status);
		assertEquals("Second Character", second.displayName);
		assertEquals(Integer.valueOf(0), finalResult(0).loginIndex);
		assertNoCredentials();
	}

	@Test
	public void lookupFailureDoesNotReuseClientLoginIndex() throws Exception
	{
		when(authClient.getAccounts("broken-session")).thenThrow(new java.io.IOException("session-secret"));
		create("查询异常账号----broken-session----42\n账号乙----session-b----7");
		ticks(3);
		assertNull(finalResult(0).loginIndex);
		assertNull(finalResult(0).displayName);
		assertEquals("会话无效或查询异常", finalResult(0).status);
		assertFalse(results.stream().anyMatch(result -> result.status.contains("session-secret")));
	}

	@Test
	public void stoppedBatchFinishesUntestedRowsWithoutLoggingThemIn() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		cancelled.set(true);
		ticks(2);
		assertEquals("已停止", finalResult(0).status);
		assertEquals("已停止", finalResult(1).status);
		assertNull(finalResult(1).loginIndex);
		assertNull(finalResult(1).displayName);
		verify(authClient, never()).getAccounts("session-b");
		assertEquals(1, completions.get());
	}

	@Test
	public void roleNameArrivesBeforeLoginAndIsKeptWhenTheUserStops() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(2);
		JagexCharacterResult named = results.stream().filter(result -> "First Character".equals(result.displayName))
			.findFirst().orElseThrow(() -> new AssertionError("Role name must be published after lookup"));
		assertFalse(named.terminal);
		assertNull(named.loginIndex);
		cancelled.set(true);
		ticks(1);
		assertEquals("First Character", finalResult(0).displayName);
		assertNull(finalResult(1).displayName);
		manager.verify(() -> LoginManager.loginJagexAccount(anyString(), anyString(), anyString(), eq(361),
			any(BooleanSupplier.class)), never());
	}

	@Test
	public void normalIndex9StartsTheNextAccountWithoutAdvancingTheClock() throws Exception
	{
		assertNextAccountStartsImmediately(9, "正常");
	}

	@Test
	public void bannedIndex14StartsTheNextAccountWithoutAdvancingTheClock() throws Exception
	{
		assertNextAccountStartsImmediately(14, "封停");
	}

	private void assertNextAccountStartsImmediately(int index, String status) throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		long answeredAt = clock.get();
		when(client.getLoginIndex()).thenReturn(index);
		if (index == 9)
		{
			manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen("First Character")).thenReturn(true);
		}

		batch.run();

		assertEquals(answeredAt, clock.get());
		verify(authClient).getAccounts("session-b");
		verifySubmitted("session-b", "7", "Second Character");
		assertEquals(status, finalResult(0).status);
		assertEquals(Integer.valueOf(index), finalResult(0).loginIndex);
		assertEquals("First Character", finalResult(0).displayName);
		assertFalse(results.stream().anyMatch(result -> result.rowIndex == 1 && result.terminal));
		player.verifyNoInteractions();
	}

	@Test
	public void finalNormalAndBannedAnswersFinishWithoutAnotherTick() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen("First Character")).thenReturn(true);
		batch.run();
		long answeredAt = clock.get();
		when(client.getLoginIndex()).thenReturn(14);

		batch.run();

		assertEquals(answeredAt, clock.get());
		assertEquals(1, completions.get());
		assertEquals("正常", finalResult(0).status);
		assertEquals(Integer.valueOf(9), finalResult(0).loginIndex);
		assertEquals("封停", finalResult(1).status);
		assertEquals(Integer.valueOf(14), finalResult(1).loginIndex);
		assertContains("列表测试完成；汇总：成功1，失败1，未完成0");
		player.verifyNoInteractions();
	}

	@Test
	public void immediateAdvanceStillRespectsAnActiveClientLogin() throws Exception
	{
		create("账号甲----session-a----42\n账号乙----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(14);
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(true);

		batch.run();

		verify(authClient).getAccounts("session-b");
		manager.verify(() -> LoginManager.loginJagexAccount(eq("session-b"), eq("7"), eq("Second Character"),
			eq(361), any(BooleanSupplier.class)), never());
		manager.when(LoginManager::isLoginAttemptActive).thenReturn(false);
		batch.run();
		verifySubmitted("session-b", "7", "Second Character");
	}

	@Test
	public void immediateAdvancePastAnInvalidRowDoesNotRetestThePreviousAccount() throws Exception
	{
		create("账号甲----session-a----42\ninvalid-format\n账号乙----session-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(14);

		batch.run();
		assertEquals("格式错误", finalResult(1).status);
		assertEquals(0, completions.get());
		batch.run();
		batch.run();

		verifySubmitted("session-b", "7", "Second Character");
		verify(authClient, times(1)).getAccounts("session-a");
		assertEquals(Integer.valueOf(14), finalResult(0).loginIndex);
	}

	@Test
	public void stoppingFromAConfirmedResultPreventsImmediateNextLookup() throws Exception
	{
		batch = new JagexCharacterBatch(client, clientThread, events, authClient,
			JagexCharacterInput.parse("账号甲----session-a----42\n账号乙----session-b----7"),
			cancelled::get, output::add, result ->
			{
				results.add(result);
				if (result.rowIndex == 0 && result.terminal)
				{
					cancelled.set(true);
				}
			}, completions::incrementAndGet, clock::get);
		ticks(3);
		when(client.getLoginIndex()).thenReturn(14);

		batch.run();

		assertEquals("封停", finalResult(0).status);
		assertEquals("已停止", finalResult(1).status);
		verify(authClient, never()).getAccounts("session-b");
		assertEquals(1, completions.get());
	}

	private JagexCharacterResult finalResult(int row)
	{
		return results.stream().filter(result -> result.rowIndex == row && result.terminal)
			.findFirst().orElseThrow(() -> new AssertionError("Missing terminal row " + row));
	}

	private void create(String input)
	{
		batch = new JagexCharacterBatch(client, clientThread, events, authClient, JagexCharacterInput.parse(input),
			cancelled::get, output::add, results::add, completions::incrementAndGet, clock::get);
	}

	private void ticks(int count)
	{
		for (int index = 0; index < count; index++)
		{
			clock.addAndGet(200);
			batch.run();
		}
	}

	private void loggedIn(String name, long hash)
	{
		Player local = mock(Player.class);
		when(local.getName()).thenReturn(name);
		when(local.getWorldLocation()).thenReturn(new WorldPoint(3200, 3200, 0));
		when(client.getLocalPlayer()).thenReturn(local);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getAccountHash()).thenReturn(hash);
	}

	private void loginScreen()
	{
		when(client.getLocalPlayer()).thenReturn(null);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getLoginIndex()).thenReturn(10);
	}

	private void verifySubmitted(String session, String id, String name)
	{
		manager.verify(() -> LoginManager.loginJagexAccount(eq(session), eq(id), eq(name), eq(361),
			any(BooleanSupplier.class)), times(1));
	}

	private void assertContains(String text)
	{
		assertTrue("Expected: " + text + " in " + output, output.stream().anyMatch(line -> line.contains(text)));
	}

	private void assertNoCredentials()
	{
		String logs = String.join("", output);
		assertFalse(logs.contains("session-a"));
		assertFalse(logs.contains("session-b"));
	}

	private static Account account(long id, String name)
	{
		Account account = new Account();
		account.setAccountId(id);
		account.setDisplayName(name);
		return account;
	}
}
