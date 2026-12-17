/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.runelite.client.game.ItemManager;

@Singleton
class BankValueHighlighterItemFilter
{
	private static final Pattern DISPLAY_ID = Pattern.compile(".*\\((-?\\d+)\\)\\s*$");
	private static final Pattern NUMBER = Pattern.compile("-?\\d+");
	private static final Pattern SEPARATOR = Pattern.compile("[,;，；\\r\\n]+");

	private final ItemManager itemManager;
	private volatile FilterState state = FilterState.EMPTY;

	@Inject
	BankValueHighlighterItemFilter(ItemManager itemManager)
	{
		this.itemManager = itemManager;
	}

	void update(String value)
	{
		final Set<Integer> itemIds = new HashSet<>();
		final Set<String> itemNames = new HashSet<>();
		for (FilterToken token : parse(value))
		{
			if (token.itemId != null && token.itemId >= 0)
			{
				itemIds.add(token.itemId);
				itemIds.add(canonicalize(token.itemId));
			}
			else if (!token.normalizedName.isEmpty())
			{
				itemNames.add(token.normalizedName);
			}
		}
		state = new FilterState(Collections.unmodifiableSet(itemIds), Collections.unmodifiableSet(itemNames));
	}

	boolean isExcluded(int itemId, int canonicalId, String name)
	{
		final FilterState current = state;
		return current.itemIds.contains(itemId) || current.itemIds.contains(canonicalId)
			|| current.itemNames.contains(normalizeName(name));
	}

	String mergeSelection(String currentValue, List<BankValueHighlighterCandidate> candidates,
		Set<Integer> selectedIds)
	{
		final Set<Integer> candidateIds = candidates.stream()
			.map(BankValueHighlighterCandidate::getCanonicalId).collect(Collectors.toSet());
		final Set<String> candidateNames = candidates.stream()
			.map(BankValueHighlighterCandidate::getName).map(BankValueHighlighterItemFilter::normalizeName)
			.collect(Collectors.toSet());
		final LinkedHashSet<String> merged = new LinkedHashSet<>();
		for (FilterToken token : parse(currentValue))
		{
			final boolean belongsToCandidate = token.itemId != null
				? candidateIds.contains(token.itemId) || candidateIds.contains(canonicalize(token.itemId))
				: candidateNames.contains(token.normalizedName);
			if (!belongsToCandidate)
			{
				merged.add(token.raw);
			}
		}

		candidates.stream()
			.filter(candidate -> selectedIds.contains(candidate.getCanonicalId()))
			.sorted(Comparator.comparing(BankValueHighlighterCandidate::getName, String.CASE_INSENSITIVE_ORDER)
				.thenComparingInt(BankValueHighlighterCandidate::getCanonicalId))
			.map(formatCandidate())
			.forEach(merged::add);
		return String.join(", ", merged);
	}

	private static Function<BankValueHighlighterCandidate, String> formatCandidate()
	{
		return candidate -> candidate.getName().replace(',', ' ').trim()
			+ " (" + candidate.getCanonicalId() + ")";
	}

	private int canonicalize(int itemId)
	{
		try
		{
			return itemManager.canonicalize(itemId);
		}
		catch (RuntimeException ex)
		{
			return itemId;
		}
	}

	private static List<FilterToken> parse(String value)
	{
		if (value == null || value.trim().isEmpty())
		{
			return Collections.emptyList();
		}
		final List<FilterToken> tokens = new ArrayList<>();
		for (String part : SEPARATOR.split(value))
		{
			final String raw = part.trim();
			if (raw.isEmpty())
			{
				continue;
			}
			Integer itemId = null;
			final Matcher displayMatcher = DISPLAY_ID.matcher(raw);
			final String idText = displayMatcher.matches() ? displayMatcher.group(1)
				: NUMBER.matcher(raw).matches() ? raw : null;
			if (idText != null)
			{
				try
				{
					itemId = Integer.valueOf(idText);
				}
				catch (NumberFormatException ignored)
				{
					// Preserve an out-of-range value as a name token instead of discarding user input.
				}
			}
			tokens.add(new FilterToken(raw, itemId, itemId == null ? normalizeName(raw) : ""));
		}
		return tokens;
	}

	private static String normalizeName(String name)
	{
		return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
	}

	private static final class FilterState
	{
		private static final FilterState EMPTY = new FilterState(Collections.emptySet(), Collections.emptySet());
		private final Set<Integer> itemIds;
		private final Set<String> itemNames;

		private FilterState(Set<Integer> itemIds, Set<String> itemNames)
		{
			this.itemIds = itemIds;
			this.itemNames = itemNames;
		}
	}

	private static final class FilterToken
	{
		private final String raw;
		private final Integer itemId;
		private final String normalizedName;

		private FilterToken(String raw, Integer itemId, String normalizedName)
		{
			this.raw = raw;
			this.itemId = itemId;
			this.normalizedName = normalizedName;
		}
	}
}
