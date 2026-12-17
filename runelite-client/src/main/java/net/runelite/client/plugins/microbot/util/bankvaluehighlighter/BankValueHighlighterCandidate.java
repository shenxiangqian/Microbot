/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

final class BankValueHighlighterCandidate
{
	private final int canonicalId;
	private int displayItemId;
	private final String name;
	private boolean bank;
	private boolean inventory;
	private int quantity;
	private long stackValue;
	private boolean excluded;

	BankValueHighlighterCandidate(int canonicalId, int displayItemId, String name)
	{
		this.canonicalId = canonicalId;
		this.displayItemId = displayItemId;
		this.name = name;
	}

	void include(boolean fromBank, int itemId, int stackQuantity, long value)
	{
		bank |= fromBank;
		inventory |= !fromBank;
		if (value > stackValue)
		{
			displayItemId = itemId;
			quantity = stackQuantity;
			stackValue = value;
		}
	}

	int getCanonicalId()
	{
		return canonicalId;
	}

	int getDisplayItemId()
	{
		return displayItemId;
	}

	String getName()
	{
		return name;
	}

	int getQuantity()
	{
		return quantity;
	}

	long getStackValue()
	{
		return stackValue;
	}

	String getSource()
	{
		return bank && inventory ? "银行 / 背包" : bank ? "银行" : "背包";
	}

	boolean isExcluded()
	{
		return excluded;
	}

	void setExcluded(boolean excluded)
	{
		this.excluded = excluded;
	}
}
