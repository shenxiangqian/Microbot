package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JagexCharacterLookupTaskTest
{
	@Test
	public void acceptsBothSeparatorsAndKeepsOriginalLineNumbers() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("session-alpha")).thenReturn(new Account[]{account(42, "First Character")});
		when(client.getAccounts("session-beta")).thenReturn(new Account[]{account(7, "Second Character")});
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client,
			"\r\n session-alpha ---- 00042 \r\n\r\n session-beta \t 7 \n", () -> false, output::add).run();

		assertLineContains(output, 2, "First Character");
		assertLineContains(output, 4, "Second Character");
		assertSummary(output, 2, 0);
		verify(client).getAccounts("session-alpha");
		verify(client).getAccounts("session-beta");
		assertNoSecrets(output, "session-alpha", "session-beta");
	}

	@Test
	public void fetchesEachSessionOnceAndMatchesEachRequestedCharacter() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("shared-session")).thenReturn(new Account[]{
			account(42, "First Character"), account(7, "Second Character")
		});
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client,
			"shared-session----42\nshared-session\t7\nshared-session----42", () -> false, output::add).run();

		assertLineContains(output, 1, "First Character");
		assertLineContains(output, 2, "Second Character");
		assertLineContains(output, 3, "First Character");
		assertSummary(output, 3, 0);
		verify(client, times(1)).getAccounts("shared-session");
	}

	@Test
	public void rejectsMalformedRowsWithoutSendingTheirCredentials() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		List<String> output = new ArrayList<>();
		String input = "missing-separator\n----42\nsecret-empty-id----\n"
			+ "secret-extra----42----7\nsecret-extra-tab\t42\t7\n"
			+ "secret-negative-----1\nsecret-zero----0\nsecret-text----abc\n"
			+ "secret-overflow----9223372036854775808";

		new JagexCharacterLookupTask(client, input, () -> false, output::add).run();

		for (int line = 1; line <= 9; line++)
		{
			assertLineContains(output, line, "格式错误");
		}
		assertSummary(output, 0, 9);
		verify(client, never()).getAccounts(anyString());
		assertNoSecrets(output, "missing-separator", "secret-");
	}

	@Test
	public void cachesRequestFailuresAndContinuesWithOtherSessions() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("failed-session")).thenThrow(new IOException("private-error failed-session"));
		when(client.getAccounts("runtime-session")).thenThrow(new IllegalStateException("private-runtime"));
		when(client.getAccounts("working-session")).thenReturn(new Account[]{account(7, "Working Character")});
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client,
			"failed-session----42\nfailed-session----7\nruntime-session----42\nworking-session----7",
			() -> false, output::add).run();

		assertLineContains(output, 1, "查询失败");
		assertLineContains(output, 2, "查询失败");
		assertLineContains(output, 3, "查询失败");
		assertLineContains(output, 4, "Working Character");
		assertSummary(output, 1, 3);
		verify(client, times(1)).getAccounts("failed-session");
		assertNoSecrets(output, "failed-session", "runtime-session", "working-session", "private-error", "private-runtime");
	}

	@Test
	public void distinguishesMissingCharacterAndMissingDisplayName() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("empty-accounts")).thenReturn(null);
		when(client.getAccounts("missing-character")).thenReturn(new Account[]{account(7, "Other Character")});
		when(client.getAccounts("empty-names")).thenReturn(new Account[]{account(42, "  "), account(7, null)});
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client,
			"empty-accounts----42\nmissing-character----42\nempty-names----42\nempty-names----7",
			() -> false, output::add).run();

		assertLineContains(output, 1, "查询失败");
		assertLineContains(output, 2, "未找到指定角色");
		assertLineContains(output, 3, "角色名为空");
		assertLineContains(output, 4, "角色名为空");
		assertSummary(output, 0, 4);
		assertNoSecrets(output, "Other Character");
	}

	@Test
	public void emptyConfigurationDoesNotRequestAccounts() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client, " \r\n\t\n", () -> false, output::add).run();

		assertTrue(output.stream().anyMatch(line -> line.contains("账号列表为空")));
		verify(client, never()).getAccounts(anyString());
	}

	@Test
	public void cancellationBeforeStartingMakesNoRequestsOrOutput() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client, "cancelled-session----42", () -> true, output::add).run();

		assertTrue(output.isEmpty());
		verify(client, never()).getAccounts(anyString());
	}

	@Test
	public void cancellationDuringRequestDiscardsLateResultsAndFollowingRows() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		AtomicBoolean cancelled = new AtomicBoolean();
		when(client.getAccounts("late-session")).thenAnswer(invocation ->
		{
			cancelled.set(true);
			return new Account[]{account(42, "Late Character")};
		});
		List<String> output = new ArrayList<>();

		new JagexCharacterLookupTask(client, "late-session----42\nnext-session----7",
			cancelled::get, output::add).run();

		verify(client).getAccounts("late-session");
		verify(client, never()).getAccounts("next-session");
		assertNoSecrets(output, "Late Character", "late-session");
		assertFalse(output.stream().anyMatch(line -> line.contains("完成：")));
	}

	@Test
	public void interruptedWorkerStopsWithoutClearingItsInterrupt() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		List<String> output = new ArrayList<>();
		Thread.currentThread().interrupt();
		try
		{
			new JagexCharacterLookupTask(client, "interrupted-session----42", () -> false, output::add).run();

			assertTrue(Thread.currentThread().isInterrupted());
			assertTrue(output.isEmpty());
			verify(client, never()).getAccounts(anyString());
		}
		finally
		{
			Thread.interrupted();
		}
	}

	@Test
	public void loginModeUsesOnlyFirstNonEmptyRowAndNormalizesItsId() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("first-session")).thenReturn(new Account[]{account(42, "First Character")});
		List<String> output = new ArrayList<>();
		List<String[]> selected = new ArrayList<>();

		new JagexCharacterLookupTask(client, "\n first-session \t 00042 \nsecond-session----7",
			() -> false, output::add,
			(sessionId, characterId, name) -> selected.add(new String[]{sessionId, characterId, name})).run();

		assertEquals(1, selected.size());
		assertArrayEquals(new String[]{"first-session", "42", "First Character"}, selected.get(0));
		verify(client).getAccounts("first-session");
		verify(client, never()).getAccounts("second-session");
		assertLineContains(output, 2, "First Character");
		assertFalse(output.stream().anyMatch(message -> message.contains("完成：")));
	}

	@Test
	public void loginModeDoesNotSkipMalformedFirstRow() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		List<String> output = new ArrayList<>();
		AtomicBoolean selected = new AtomicBoolean();

		new JagexCharacterLookupTask(client, "\nmalformed-row\nsecond-session----7",
			() -> false, output::add, (sessionId, characterId, name) -> selected.set(true)).run();

		assertFalse(selected.get());
		assertLineContains(output, 2, "格式错误");
		verify(client, never()).getAccounts(anyString());
	}

	@Test
	public void loginModeDoesNotSubmitOrTryAnotherRowWhenLookupFails() throws Exception
	{
		JagexAuthClient client = mock(JagexAuthClient.class);
		when(client.getAccounts("failed-session")).thenThrow(new IOException("private failed-session"));
		List<String> output = new ArrayList<>();
		AtomicBoolean selected = new AtomicBoolean();

		new JagexCharacterLookupTask(client, "failed-session----42\nsecond-session----7",
			() -> false, output::add, (sessionId, characterId, name) -> selected.set(true)).run();

		assertFalse(selected.get());
		assertLineContains(output, 1, "查询失败");
		verify(client, never()).getAccounts("second-session");
		assertNoSecrets(output, "failed-session", "private");
	}

	private static void assertLineContains(List<String> output, int line, String expected)
	{
		assertTrue("Expected a result for input line " + line,
			output.stream().anyMatch(message -> message.contains("第" + line + "行") && message.contains(expected)));
	}

	private static void assertSummary(List<String> output, int successes, int failures)
	{
		assertTrue("Expected batch summary", output.stream().anyMatch(message ->
			message.contains("完成：") && message.contains("成功" + successes) && message.contains("失败" + failures)));
	}

	private static void assertNoSecrets(List<String> output, String... secrets)
	{
		String text = String.join("\n", output);
		for (String secret : secrets)
		{
			assertFalse("Output contains private input or an unrelated character", text.contains(secret));
		}
	}

	private static Account account(long id, String name)
	{
		Account account = new Account();
		account.setAccountId(id);
		account.setDisplayName(name);
		return account;
	}
}
