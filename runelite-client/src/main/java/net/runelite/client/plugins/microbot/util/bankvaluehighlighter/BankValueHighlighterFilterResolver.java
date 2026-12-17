/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.client.game.ItemManager;
import net.runelite.http.api.item.ItemPrice;

@Singleton
class BankValueHighlighterFilterResolver
{
	private static final Pattern DISPLAY_ID = Pattern.compile(".*\\((-?\\d+)\\)\\s*$");
	private static final Pattern NUMBER = Pattern.compile("-?\\d+");
	private static final Pattern SEPARATOR = Pattern.compile("[,;，；\\r\\n]+");

	private final Client client;
	private final ItemManager itemManager;

	@Inject
	BankValueHighlighterFilterResolver(Client client, ItemManager itemManager)
	{
		this.client = client;
		this.itemManager = itemManager;
	}

	Resolution resolve(String input)
	{
		final String query = input == null ? "" : input.trim();
		if (query.isEmpty())
		{
			return Resolution.error("请输入物品名称或 ID。");
		}

		final Matcher displayMatcher = DISPLAY_ID.matcher(query);
		final String idText = displayMatcher.matches() ? displayMatcher.group(1)
			: NUMBER.matcher(query).matches() ? query : null;
		if (idText != null)
		{
			try
			{
				return resolveId(Integer.parseInt(idText));
			}
			catch (NumberFormatException ex)
			{
				return Resolution.error("物品 ID 格式不正确。");
			}
		}

		final Map<Integer, BankValueHighlighterFilteredItem> matches = new LinkedHashMap<>();
		for (ItemPrice result : itemManager.search(query))
		{
			if (!query.equalsIgnoreCase(result.getName()))
			{
				continue;
			}
			final Resolution resolved = resolveId(result.getId());
			if (resolved.isSuccess())
			{
				matches.put(resolved.getItem().getCanonicalId(), resolved.getItem());
			}
		}
		if (matches.isEmpty())
		{
			return Resolution.error("没有找到名称完全匹配且可交易的物品。");
		}
		if (matches.size() > 1)
		{
			return Resolution.error("存在多个同名物品，请改用物品 ID 添加。");
		}
		return Resolution.success(matches.values().iterator().next());
	}

	List<BankValueHighlighterFilteredItem> resolveAll(String configuredValue)
	{
		final Map<Integer, BankValueHighlighterFilteredItem> resolved = new LinkedHashMap<>();
		if (configuredValue == null || configuredValue.trim().isEmpty())
		{
			return new ArrayList<>();
		}
		for (String token : SEPARATOR.split(configuredValue))
		{
			final Resolution resolution = resolve(token);
			if (resolution.isSuccess())
			{
				resolved.put(resolution.getItem().getCanonicalId(), resolution.getItem());
			}
		}
		return sorted(resolved.values());
	}

	String format(Collection<BankValueHighlighterFilteredItem> items)
	{
		final Map<Integer, BankValueHighlighterFilteredItem> unique = new LinkedHashMap<>();
		for (BankValueHighlighterFilteredItem item : items)
		{
			unique.put(item.getCanonicalId(), item);
		}
		final StringBuilder value = new StringBuilder();
		for (BankValueHighlighterFilteredItem item : sorted(unique.values()))
		{
			if (value.length() > 0)
			{
				value.append('\n');
			}
			value.append(item.format());
		}
		return value.toString();
	}

	private Resolution resolveId(int itemId)
	{
		if (itemId < 0 || itemId >= client.getItemCount())
		{
			return Resolution.error("物品 ID 不存在。");
		}
		try
		{
			final ItemComposition composition = itemManager.getItemComposition(itemId);
			if (!validTradeableComposition(composition))
			{
				return Resolution.error("该物品不存在或不能直接交易。");
			}
			final int canonicalId = itemManager.canonicalize(itemId);
			final ItemComposition canonical = itemManager.getItemComposition(canonicalId);
			final String name = validTradeableComposition(canonical)
				? canonical.getName() : composition.getName();
			return Resolution.success(new BankValueHighlighterFilteredItem(canonicalId, itemId, name));
		}
		catch (RuntimeException ex)
		{
			return Resolution.error("物品 ID 不存在。");
		}
	}

	private static boolean validTradeableComposition(ItemComposition composition)
	{
		return composition != null && composition.isTradeable() && composition.getName() != null
			&& !"null".equals(composition.getName().toLowerCase(Locale.ROOT));
	}

	private static List<BankValueHighlighterFilteredItem> sorted(
		Collection<BankValueHighlighterFilteredItem> items)
	{
		final List<BankValueHighlighterFilteredItem> result = new ArrayList<>(items);
		result.sort(Comparator.comparing(BankValueHighlighterFilteredItem::getName,
			String.CASE_INSENSITIVE_ORDER).thenComparingInt(BankValueHighlighterFilteredItem::getCanonicalId));
		return result;
	}

	static final class Resolution
	{
		private final BankValueHighlighterFilteredItem item;
		private final String error;

		private Resolution(BankValueHighlighterFilteredItem item, String error)
		{
			this.item = item;
			this.error = error;
		}

		static Resolution success(BankValueHighlighterFilteredItem item)
		{
			return new Resolution(item, null);
		}

		static Resolution error(String error)
		{
			return new Resolution(null, error);
		}

		boolean isSuccess()
		{
			return item != null;
		}

		BankValueHighlighterFilteredItem getItem()
		{
			return item;
		}

		String getError()
		{
			return error;
		}
	}
}
