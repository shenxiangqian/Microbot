/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

final class BankValueHighlighterCandidateStack
{
	private final int canonicalId;
	private final int itemId;
	private final String name;
	private final int quantity;
	private final long stackValue;

	BankValueHighlighterCandidateStack(int canonicalId, int itemId, String name, int quantity, long stackValue)
	{
		this.canonicalId = canonicalId;
		this.itemId = itemId;
		this.name = name;
		this.quantity = quantity;
		this.stackValue = stackValue;
	}

	int getCanonicalId()
	{
		return canonicalId;
	}

	int getItemId()
	{
		return itemId;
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
}
