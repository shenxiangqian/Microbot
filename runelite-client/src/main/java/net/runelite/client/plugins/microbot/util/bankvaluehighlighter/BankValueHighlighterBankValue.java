/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.Locale;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.QuantityFormatter;

/** Holds a bank snapshot for this client only. All access is on the client thread. */
@Singleton
class BankValueHighlighterBankValue
{
	private final Client client;
	private final BankValueHighlighterItemEvaluator evaluator;
	private final ContainerSnapshot bankSnapshot = new ContainerSnapshot();
	private final ContainerSnapshot inventorySnapshot = new ContainerSnapshot();
	private boolean invalidated = true;
	private boolean known;
	private boolean ownerKnown;
	private long ownerAccountHash;
	private long totalValue;
	private int qualifyingStacks;
	private String totalText = "";

	@Inject
	BankValueHighlighterBankValue(Client client, BankValueHighlighterItemEvaluator evaluator)
	{
		this.client = client;
		this.evaluator = evaluator;
	}

	void refresh()
	{
		checkAccount();
		if (!isBankOpen())
		{
			return;
		}
		final boolean bankChanged = bankSnapshot.capture(client.getItemContainer(InventoryID.BANK));
		final boolean inventoryChanged = inventorySnapshot.capture(client.getItemContainer(InventoryID.INVENTORY));
		if (bankChanged || invalidated)
		{
			bankSnapshot.rebuild(evaluator);
			updateTotal();
		}
		if (inventoryChanged || invalidated)
		{
			inventorySnapshot.rebuild(evaluator);
		}
		known = bankSnapshot.captured;
		invalidated = false;
	}

	/** Changes while the bank is closed are deferred until the next explicit refresh. */
	void invalidate()
	{
		invalidated = true;
	}

	private void updateTotal()
	{
		totalValue = 0;
		qualifyingStacks = 0;
		for (Item item : bankSnapshot.items)
		{
			if (!valid(item))
			{
				continue;
			}
			final CachedHighlight highlight = bankSnapshot.highlights.get(key(item.getId(), item.getQuantity()));
			if (highlight != null && highlight.value >= 0)
			{
				totalValue += highlight.value;
				qualifyingStacks++;
			}
		}
		totalText = bankSnapshot.captured
			? QuantityFormatter.quantityToStackSize(totalValue).toLowerCase(Locale.ROOT) + " GP" : "";
	}

	void reset()
	{
		bankSnapshot.clear();
		inventorySnapshot.clear();
		invalidated = true;
		known = false;
		ownerKnown = false;
		ownerAccountHash = 0;
		totalValue = 0;
		qualifyingStacks = 0;
		totalText = "";
	}

	boolean isKnown()
	{
		return known && ownerKnown && ownerAccountHash == client.getAccountHash();
	}

	long getTotalValue()
	{
		return totalValue;
	}

	String getTotalText()
	{
		return totalText;
	}

	CachedHighlight getHighlight(int itemId, int quantity)
	{
		final long key = key(itemId, quantity);
		CachedHighlight highlight = bankSnapshot.highlights.get(key);
		if (highlight == null)
		{
			highlight = inventorySnapshot.highlights.get(key);
		}
		return highlight != null && highlight.value >= 0 ? highlight : null;
	}

	int getQualifyingStacks()
	{
		return qualifyingStacks;
	}

	boolean isBankOpen()
	{
		return client.getGameState() == GameState.LOGGED_IN
			&& (visible(InterfaceID.Bankmain.UNIVERSE) || visible(InterfaceID.Bankmain.ITEMS));
	}

	private boolean visible(int component)
	{
		final Widget widget = client.getWidget(component);
		return widget != null && !widget.isHidden();
	}

	private void checkAccount()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		final long accountHash = client.getAccountHash();
		if (ownerKnown && accountHash != ownerAccountHash)
		{
			reset();
		}
		ownerKnown = true;
		ownerAccountHash = accountHash;
	}

	private static boolean valid(Item item)
	{
		return item != null && item.getId() >= 0 && item.getQuantity() > 0;
	}

	private static long key(int itemId, int quantity)
	{
		return ((long) itemId << 32) | (quantity & 0xffffffffL);
	}

	static final class CachedHighlight
	{
		private static final CachedHighlight EXCLUDED =
			new CachedHighlight(BankValueHighlighterItemEvaluator.NOT_ELIGIBLE);
		private final long value;
		private final String text;

		CachedHighlight(long value)
		{
			this.value = value;
			text = value >= 0 ? QuantityFormatter.quantityToStackSize(value) : "";
		}

		long getValue()
		{
			return value;
		}

		String getText()
		{
			return text;
		}
	}

	private static final class ContainerSnapshot
	{
		private static final Item[] EMPTY = new Item[0];
		private Item[] items = EMPTY;
		private boolean captured;
		private final Long2ObjectOpenHashMap<CachedHighlight> highlights = new Long2ObjectOpenHashMap<>();

		private boolean capture(ItemContainer container)
		{
			if (container == null)
			{
				return false;
			}
			final Item[] current = container.getItems();
			if (captured && Arrays.equals(items, current))
			{
				return false;
			}
			// Item is immutable. Only the array needs copying, once per contents change.
			items = current.clone();
			captured = true;
			return true;
		}

		private void rebuild(BankValueHighlighterItemEvaluator evaluator)
		{
			highlights.clear();
			for (Item item : items)
			{
				if (!valid(item))
				{
					continue;
				}
				final long key = key(item.getId(), item.getQuantity());
				if (!highlights.containsKey(key))
				{
					final long value = evaluator.getHighlightValue(item.getId(), item.getQuantity());
					highlights.put(key, value >= 0 ? new CachedHighlight(value) : CachedHighlight.EXCLUDED);
				}
			}
		}

		private void clear()
		{
			items = EMPTY;
			captured = false;
			highlights.clear();
		}
	}
}
