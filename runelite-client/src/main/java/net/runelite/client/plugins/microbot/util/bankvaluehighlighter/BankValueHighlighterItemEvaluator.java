/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import net.runelite.api.ItemComposition;
import net.runelite.client.game.ItemManager;

@Singleton
class BankValueHighlighterItemEvaluator
{
	static final long NOT_ELIGIBLE = -1L;

	private final ItemManager itemManager;
	private final BankValueHighlighterConfig config;
	private final BankValueHighlighterItemFilter itemFilter;

	@Inject
	BankValueHighlighterItemEvaluator(ItemManager itemManager, BankValueHighlighterConfig config,
		BankValueHighlighterItemFilter itemFilter)
	{
		this.itemManager = itemManager;
		this.config = config;
		this.itemFilter = itemFilter;
	}

	long getHighlightValue(int itemId, int quantity)
	{
		final ItemComposition composition = getTradeableComposition(itemId, quantity);
		if (composition == null)
		{
			return NOT_ELIGIBLE;
		}
		final long value = eligibleStackValue(itemId, quantity);
		if (value == NOT_ELIGIBLE)
		{
			return NOT_ELIGIBLE;
		}
		final int canonicalId = itemManager.canonicalize(itemId);
		if (itemFilter.isExcluded(itemId, canonicalId, composition.getName()))
		{
			return NOT_ELIGIBLE;
		}
		return value;
	}

	BankValueHighlighterCandidateStack getCandidateStack(int itemId, int quantity)
	{
		final ItemComposition composition = getTradeableComposition(itemId, quantity);
		if (composition == null)
		{
			return null;
		}
		final long value = eligibleStackValue(itemId, quantity);
		if (value == NOT_ELIGIBLE)
		{
			return null;
		}
		return new BankValueHighlighterCandidateStack(itemManager.canonicalize(itemId), itemId,
			composition.getName(), quantity, value);
	}

	private ItemComposition getTradeableComposition(int itemId, int quantity)
	{
		if (itemId < 0 || quantity <= 0)
		{
			return null;
		}
		final ItemComposition composition = itemManager.getItemComposition(itemId);
		if (composition == null || !composition.isTradeable())
		{
			return null;
		}
		return composition;
	}

	private long eligibleStackValue(int itemId, int quantity)
	{
		final long unitPrice = itemManager.getItemPrice(itemId);
		if (unitPrice <= 0)
		{
			return NOT_ELIGIBLE;
		}
		final long value = unitPrice * quantity;
		return value >= Math.max(0, config.minimumStackValue()) ? value : NOT_ELIGIBLE;
	}
}
