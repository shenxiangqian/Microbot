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
		create("session-a----42\n\nsession-b\t7");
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
		create("bad-format\n\nbroken-session----42\nsession-a----42");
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
		create("session-a----42\nsession-a----7");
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
		create("session-a----42\nsession-b----7");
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
		create("session-a----42\nsession-b----7");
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
		create("session-a----42\nsession-b----7");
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
		create("session-a----42\nsession-b----7");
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
		create("session-a----42\nsession-b----7");
		ticks(3);
		when(client.getGameState()).thenReturn(GameState.LOGGING_IN);
		clock.addAndGet(45_001);
		ticks(3);
		verify(authClient, never()).getAccounts("session-b");
		assertContains("登录未得到可继续的结果");
		assertContains("未完成2");
	}

	@Test
	public void retryScreen9CountsAsFailureAndTheNextAccountIsTested() throws Exception
	{
		create("session-a----42\nsession-b----7");
		ticks(3);
		when(client.getLoginIndex()).thenReturn(9);
		manager.when(() -> LoginManager.completeExplicitLoginOnRetryScreen("First Character")).thenReturn(true);
		ticks(2);
		assertContains("loginIndex=9");
		assertEquals(0, completions.get());
		clock.addAndGet(5_100);
		ticks(1);
		loginScreen();
		ticks(2);
		verifySubmitted("session-b", "7", "Second Character");
		loggedIn("Second Character", 200);
		ticks(2);
		loginScreen();
		ticks(2);

		assertContains("列表测试完成；汇总：成功1，失败1，未完成0");
		assertEquals(1, completions.get());
		assertNoCredentials();
	}

	@Test
	public void authentication429StopsTheBatch() throws Exception
	{
		create("session-a----42\nsession-b----7");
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
		create("session-a----42");
		loggedIn("Existing Character", 900);
		ticks(2);
		verify(authClient, never()).getAccounts(anyString());
		player.verifyNoInteractions();
		assertContains("请先退出到登录界面");
	}

	@Test
	public void logoutWaitsForWelcomeScreenToClose()
	{
		create("session-a----42");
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

	private void create(String input)
	{
		batch = new JagexCharacterBatch(client, clientThread, events, authClient, input, cancelled::get,
			output::add, completions::incrementAndGet, clock::get);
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
