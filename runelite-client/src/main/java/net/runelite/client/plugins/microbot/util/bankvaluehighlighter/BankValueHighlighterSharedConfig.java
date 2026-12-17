/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import java.util.Objects;

final class BankValueHighlighterSharedConfig
{
	private final int minimumStackValue;
	private final boolean highlightBankInventory;
	private final String filteredItems;

	BankValueHighlighterSharedConfig(int minimumStackValue, boolean highlightBankInventory,
		String filteredItems)
	{
		this.minimumStackValue = Math.max(0, minimumStackValue);
		this.highlightBankInventory = highlightBankInventory;
		this.filteredItems = Objects.requireNonNullElse(filteredItems, "");
	}

	int getMinimumStackValue()
	{
		return minimumStackValue;
	}

	boolean isHighlightBankInventory()
	{
		return highlightBankInventory;
	}

	String getFilteredItems()
	{
		return filteredItems;
	}
}
