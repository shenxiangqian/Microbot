package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.runelite.client.rs.auth.Account;
import net.runelite.client.rs.auth.JagexAuthClient;

/** A single background batch; credentials and account responses never become log messages. */
final class JagexCharacterLookupTask implements Runnable
{
	private static final String PREFIX = "[角色查询] ";
	private final JagexAuthClient authClient;
	private final String input;
	private final BooleanSupplier cancelled;
	private final Consumer<String> output;
	private final CharacterConsumer onCharacter;
	private final int lineOffset;
	private final Map<String, Optional<Account[]>> sessions;
	private final boolean ownsCache;
	private String failureReason = "查询失败";

	String failureReason()
	{
		return failureReason;
	}

	JagexCharacterLookupTask(JagexAuthClient authClient, String input,
		BooleanSupplier cancelled, Consumer<String> output)
	{
		this(authClient, input, cancelled, output, null);
	}

	JagexCharacterLookupTask(JagexAuthClient authClient, String input,
		BooleanSupplier cancelled, Consumer<String> output, CharacterConsumer onCharacter)
	{
		this(authClient, input, cancelled, output, onCharacter, 0, null);
	}

	JagexCharacterLookupTask(JagexAuthClient authClient, String input,
		BooleanSupplier cancelled, Consumer<String> output, CharacterConsumer onCharacter,
		int lineOffset, Map<String, Optional<Account[]>> cache)
	{
		this.authClient = authClient;
		this.input = input == null ? "" : input;
		this.cancelled = cancelled;
		this.output = output;
		this.onCharacter = onCharacter;
		this.lineOffset = lineOffset;
		this.sessions = cache == null ? new HashMap<>() : cache;
		this.ownsCache = cache == null;
	}

	@Override
	public void run()
	{
		int success = 0;
		int failed = 0;
		boolean any = false;
		try
		{
			String[] lines = input.split("\\R", -1);
			for (int index = 0; index < lines.length; index++)
			{
				if (isCancelled())
				{
					return;
				}
				String line = lines[index].strip();
				if (line.isEmpty())
				{
					continue;
				}
				if (!any)
				{
					emit("开始查询角色名");
					any = true;
				}
				String label = "第" + (lineOffset + index + 1) + "行：";
				String[] fields = line.split("----|\\t", -1);
				long characterId = parseCharacterId(fields);
				if (characterId <= 0)
				{
					failed++;
					failureReason = "格式错误";
					emit(label + "格式错误，请使用 sessionId----characterId 或 Tab 分隔，角色 ID 必须为正整数");
					if (onCharacter != null)
					{
						return;
					}
					continue;
				}

				String sessionId = fields[0].strip();
				Optional<Account[]> accounts = sessions.computeIfAbsent(sessionId, this::loadAccounts);
				if (isCancelled())
				{
					return;
				}
				if (!accounts.isPresent())
				{
					failed++;
					failureReason = "会话无效或查询异常";
					emit(label + "查询失败，会话无效或请求异常");
					if (onCharacter != null)
					{
						return;
					}
					continue;
				}

				Account match = findAccount(accounts.get(), characterId);
				if (match == null)
				{
					failed++;
					failureReason = "该会话中未找到指定角色";
					emit(label + "该会话中未找到指定角色");
				}
				else if (match.getDisplayName() == null || match.getDisplayName().isBlank())
				{
					failed++;
					failureReason = "角色名为空";
					emit(label + "角色名为空");
				}
				else
				{
					success++;
					String displayName = match.getDisplayName().replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ");
					emit(label + "成功，角色名 = " + displayName);
					if (onCharacter != null && !isCancelled())
					{
						onCharacter.accept(sessionId, Long.toString(characterId), match.getDisplayName());
					}
				}
				if (onCharacter != null)
				{
					return; // The login test uses the first non-empty row only, including its failures.
				}
			}
			if (!any)
			{
				emit("账号列表为空");
				return;
			}
			emit("完成：成功" + success + "，失败" + failed);
		}
		finally
		{
			if (ownsCache)
			{
				sessions.clear();
			}
		}
	}

	private Optional<Account[]> loadAccounts(String sessionId)
	{
		try
		{
			return Optional.ofNullable(authClient.getAccounts(sessionId));
		}
		catch (IOException | RuntimeException ex)
		{
			// Exception messages may contain authentication data or response text.
			return Optional.empty();
		}
	}

	private static long parseCharacterId(String[] fields)
	{
		if (fields.length != 2 || fields[0].isBlank() || !fields[1].strip().matches("[0-9]+"))
		{
			return -1;
		}
		try
		{
			return Long.parseLong(fields[1].strip());
		}
		catch (NumberFormatException ex)
		{
			return -1;
		}
	}

	private static Account findAccount(Account[] accounts, long characterId)
	{
		for (Account account : accounts)
		{
			if (account != null && account.getAccountId() == characterId)
			{
				return account;
			}
		}
		return null;
	}

	private boolean isCancelled()
	{
		return Thread.currentThread().isInterrupted() || cancelled.getAsBoolean();
	}

	private void emit(String message)
	{
		if (!isCancelled())
		{
			output.accept(PREFIX + message);
		}
	}

	@FunctionalInterface
	interface CharacterConsumer
	{
		void accept(String sessionId, String characterId, String displayName);
	}
}
