/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BankValueHighlighterCandidateCollectorTest
{
	private Client client;
	private BankValueHighlighterConfig config;
	private BankValueHighlighterItemEvaluator evaluator;
	private BankValueHighlighterItemFilter filter;
	private Widget bankWidget;
	private ItemContainer bank;
	private ItemContainer inventory;
	private BankValueHighlighterCandidateCollector collector;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		config = mock(BankValueHighlighterConfig.class);
		evaluator = mock(BankValueHighlighterItemEvaluator.class);
		filter = mock(BankValueHighlighterItemFilter.class);
		bankWidget = mock(Widget.class);
		bank = mock(ItemContainer.class);
		inventory = mock(ItemContainer.class);
		when(client.getWidget(InterfaceID.Bankmain.ITEMS)).thenReturn(bankWidget);
		when(client.getItemContainer(InventoryID.BANK)).thenReturn(bank);
		when(client.getItemContainer(InventoryID.INVENTORY)).thenReturn(inventory);
		when(config.highlightBankInventory()).thenReturn(true);
		collector = new BankValueHighlighterCandidateCollector(client, config, evaluator, filter);
	}

	@Test
	public void bankMustBeOpen()
	{
		when(bankWidget.isHidden()).thenReturn(true);
		BankValueHighlighterCandidateSnapshot snapshot = collector.collect();
		assertFalse(snapshot.isBankOpen());
		assertTrue(snapshot.getCandidates().isEmpty());
	}

	@Test
	public void collectsOnlyEligibleStacksAndMergesSourcesByCanonicalId()
	{
		when(bank.getItems()).thenReturn(new Item[] {new Item(1, 1), new Item(3, 1)});
		when(inventory.getItems()).thenReturn(new Item[] {new Item(2, 2), new Item(4, 1)});
		when(evaluator.getCandidateStack(1, 1)).thenReturn(stack(10, 1, "Alpha", 1, 100000));
		when(evaluator.getCandidateStack(2, 2)).thenReturn(stack(10, 2, "Alpha", 2, 200000));
		when(evaluator.getCandidateStack(4, 1)).thenReturn(stack(4, 4, "Beta", 1, 150000));
		when(filter.isExcluded(2, 10, "Alpha")).thenReturn(true);

		BankValueHighlighterCandidateSnapshot snapshot = collector.collect();
		List<BankValueHighlighterCandidate> candidates = snapshot.getCandidates();
		assertTrue(snapshot.isBankOpen());
		assertEquals(2, candidates.size());
		assertEquals("Alpha", candidates.get(0).getName());
		assertEquals("银行 / 背包", candidates.get(0).getSource());
		assertEquals(200000L, candidates.get(0).getStackValue());
		assertTrue(candidates.get(0).isExcluded());
		assertEquals("Beta", candidates.get(1).getName());
		assertEquals("背包", candidates.get(1).getSource());
	}

	@Test
	public void excludesInventoryCandidatesWhenInventoryHighlightIsDisabled()
	{
		when(config.highlightBankInventory()).thenReturn(false);
		when(bank.getItems()).thenReturn(new Item[] {new Item(1, 1)});
		when(inventory.getItems()).thenReturn(new Item[] {new Item(2, 2)});
		when(evaluator.getCandidateStack(1, 1)).thenReturn(stack(1, 1, "Bank item", 1, 100000));
		when(evaluator.getCandidateStack(2, 2)).thenReturn(stack(2, 2, "Inventory item", 2, 200000));

		List<BankValueHighlighterCandidate> candidates = collector.collect().getCandidates();
		assertEquals(1, candidates.size());
		assertEquals("Bank item", candidates.get(0).getName());
	}

	private static BankValueHighlighterCandidateStack stack(int canonicalId, int itemId,
		String name, int quantity, long value)
	{
		return new BankValueHighlighterCandidateStack(canonicalId, itemId, name, quantity, value);
	}
}
