/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import net.runelite.api.ItemComposition;
import net.runelite.client.game.ItemManager;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BankValueHighlighterItemEvaluatorTest
{
	private ItemManager itemManager;
	private BankValueHighlighterConfig config;
	private BankValueHighlighterItemFilter itemFilter;
	private ItemComposition composition;
	private BankValueHighlighterItemEvaluator evaluator;

	@Before
	public void setUp()
	{
		itemManager = mock(ItemManager.class);
		config = mock(BankValueHighlighterConfig.class);
		itemFilter = mock(BankValueHighlighterItemFilter.class);
		composition = mock(ItemComposition.class);
		evaluator = new BankValueHighlighterItemEvaluator(itemManager, config, itemFilter);
		when(config.minimumStackValue()).thenReturn(100000);
		when(itemManager.getItemComposition(1)).thenReturn(composition);
		when(itemManager.canonicalize(1)).thenReturn(1);
		when(itemManager.getItemPrice(1)).thenReturn(50000L);
		when(composition.isTradeable()).thenReturn(true);
		when(composition.getName()).thenReturn("Test item");
	}

	@Test
	public void acceptsTradeableStackAtThreshold()
	{
		assertEquals(100000L, evaluator.getHighlightValue(1, 2));
		BankValueHighlighterCandidateStack stack = evaluator.getCandidateStack(1, 2);
		assertNotNull(stack);
		assertEquals(100000L, stack.getStackValue());
	}

	@Test
	public void filterOnlyAffectsHighlightNotSelectorCandidate()
	{
		when(itemFilter.isExcluded(1, 1, "Test item")).thenReturn(true);
		assertEquals(BankValueHighlighterItemEvaluator.NOT_ELIGIBLE, evaluator.getHighlightValue(1, 2));
		assertNotNull(evaluator.getCandidateStack(1, 2));
	}

	@Test
	public void rejectsUntradeableItemBeforeReadingPrice()
	{
		when(composition.isTradeable()).thenReturn(false);
		assertEquals(BankValueHighlighterItemEvaluator.NOT_ELIGIBLE, evaluator.getHighlightValue(1, 2));
		assertNull(evaluator.getCandidateStack(1, 2));
		verify(itemManager, never()).getItemPrice(1);
	}

	@Test
	public void rejectsStackBelowThreshold()
	{
		assertEquals(BankValueHighlighterItemEvaluator.NOT_ELIGIBLE, evaluator.getHighlightValue(1, 1));
		assertNull(evaluator.getCandidateStack(1, 1));
	}
}
