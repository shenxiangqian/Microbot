/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;

@Singleton
class BankValueHighlighterCandidateCollector
{
	private final Client client;
	private final BankValueHighlighterConfig config;
	private final BankValueHighlighterItemEvaluator evaluator;
	private final BankValueHighlighterItemFilter itemFilter;

	@Inject
	BankValueHighlighterCandidateCollector(Client client, BankValueHighlighterConfig config,
		BankValueHighlighterItemEvaluator evaluator, BankValueHighlighterItemFilter itemFilter)
	{
		this.client = client;
		this.config = config;
		this.evaluator = evaluator;
		this.itemFilter = itemFilter;
	}

	BankValueHighlighterCandidateSnapshot collect()
	{
		final Widget bankItems = client.getWidget(InterfaceID.Bankmain.ITEMS);
		final ItemContainer bank = client.getItemContainer(InventoryID.BANK);
		if (bankItems == null || bankItems.isHidden() || bank == null)
		{
			return new BankValueHighlighterCandidateSnapshot(false, new ArrayList<>());
		}

		final Map<Integer, BankValueHighlighterCandidate> candidates = new LinkedHashMap<>();
		collectContainer(bank, true, candidates);
		if (config.highlightBankInventory())
		{
			collectContainer(client.getItemContainer(InventoryID.INVENTORY), false, candidates);
		}
		for (BankValueHighlighterCandidate candidate : candidates.values())
		{
			candidate.setExcluded(itemFilter.isExcluded(candidate.getDisplayItemId(),
				candidate.getCanonicalId(), candidate.getName()));
		}
		final List<BankValueHighlighterCandidate> result = new ArrayList<>(candidates.values());
		result.sort(Comparator.comparing(BankValueHighlighterCandidate::getName, String.CASE_INSENSITIVE_ORDER)
			.thenComparingInt(BankValueHighlighterCandidate::getCanonicalId));
		return new BankValueHighlighterCandidateSnapshot(true, result);
	}

	private void collectContainer(ItemContainer container, boolean bank,
		Map<Integer, BankValueHighlighterCandidate> candidates)
	{
		if (container == null)
		{
			return;
		}
		for (Item item : container.getItems())
		{
			if (item == null)
			{
				continue;
			}
			final BankValueHighlighterCandidateStack stack = evaluator.getCandidateStack(
				item.getId(), item.getQuantity());
			if (stack == null)
			{
				continue;
			}
			final BankValueHighlighterCandidate candidate = candidates.computeIfAbsent(stack.getCanonicalId(),
				id -> new BankValueHighlighterCandidate(id, stack.getItemId(), stack.getName()));
			candidate.include(bank, stack.getItemId(), stack.getQuantity(), stack.getStackValue());
		}
	}
}
