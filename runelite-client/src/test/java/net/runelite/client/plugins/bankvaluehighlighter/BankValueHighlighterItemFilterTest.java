/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.util.Arrays;
import java.util.Collections;
import net.runelite.client.game.ItemManager;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BankValueHighlighterItemFilterTest
{
	private ItemManager itemManager;
	private BankValueHighlighterItemFilter filter;

	@Before
	public void setUp()
	{
		itemManager = mock(ItemManager.class);
		when(itemManager.canonicalize(anyInt())).thenAnswer(invocation ->
		{
			int id = invocation.getArgument(0);
			return id == 2 ? 1 : id;
		});
		filter = new BankValueHighlighterItemFilter(itemManager);
	}

	@Test
	public void acceptsNamesIdsAndReadablePopupFormat()
	{
		filter.update("Abyssal whip; 2, Dragon claws (3)");
		assertTrue(filter.isExcluded(4151, 4151, "ABYSSAL WHIP"));
		assertTrue(filter.isExcluded(1, 1, "Other"));
		assertTrue(filter.isExcluded(3, 3, "Other"));
		assertFalse(filter.isExcluded(4, 4, "Other"));
	}

	@Test
	public void mergePreservesFiltersOutsideCurrentCandidateList()
	{
		BankValueHighlighterCandidate current = candidate(1, "Current item");
		BankValueHighlighterCandidate selected = candidate(3, "Selected item");
		String merged = filter.mergeSelection("Keep me, Current item (1), 99",
			Arrays.asList(current, selected), Collections.singleton(3));
		assertEquals("Keep me, 99, Selected item (3)", merged);
	}

	@Test
	public void uncheckingCandidateRemovesManualNameToken()
	{
		String merged = filter.mergeSelection("Current item, Keep me",
			Collections.singletonList(candidate(1, "Current item")), Collections.emptySet());
		assertEquals("Keep me", merged);
	}

	private static BankValueHighlighterCandidate candidate(int id, String name)
	{
		return new BankValueHighlighterCandidate(id, id, name);
	}
}
