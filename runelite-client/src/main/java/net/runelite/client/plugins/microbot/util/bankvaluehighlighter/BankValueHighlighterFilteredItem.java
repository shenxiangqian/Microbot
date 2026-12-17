/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import java.util.Objects;

final class BankValueHighlighterFilteredItem
{
	private final int canonicalId;
	private final int displayItemId;
	private final String name;

	BankValueHighlighterFilteredItem(int canonicalId, int displayItemId, String name)
	{
		this.canonicalId = canonicalId;
		this.displayItemId = displayItemId;
		this.name = name;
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

	String format()
	{
		return name.replace(',', ' ').replace(';', ' ').trim() + " (" + canonicalId + ")";
	}

	@Override
	public String toString()
	{
		return format();
	}

	@Override
	public boolean equals(Object other)
	{
		return other instanceof BankValueHighlighterFilteredItem
			&& canonicalId == ((BankValueHighlighterFilteredItem) other).canonicalId;
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(canonicalId);
	}
}
