/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.util.Arrays;
import java.util.Collections;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.client.game.ItemManager;
import net.runelite.http.api.item.ItemPrice;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class BankValueHighlighterFilterResolverTest
{
	private Client client;
	private ItemManager itemManager;
	private BankValueHighlighterFilterResolver resolver;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		itemManager = mock(ItemManager.class);
		when(client.getItemCount()).thenReturn(30000);
		resolver = new BankValueHighlighterFilterResolver(client, itemManager);
	}

	@Test
	public void validatesAndCanonicalizesItemId()
	{
		tradeable(4152, "Abyssal whip");
		tradeable(4151, "Abyssal whip");
		when(itemManager.canonicalize(4152)).thenReturn(4151);

		BankValueHighlighterFilterResolver.Resolution result = resolver.resolve("4152");

		assertTrue(result.isSuccess());
		assertEquals(4151, result.getItem().getCanonicalId());
		assertEquals("Abyssal whip (4151)", result.getItem().format());
	}

	@Test
	public void acceptsOnlyAnExactUniqueName()
	{
		ItemPrice price = price(4151, "Abyssal whip");
		when(itemManager.search("Abyssal whip")).thenReturn(Collections.singletonList(price));
		tradeable(4151, "Abyssal whip");
		when(itemManager.canonicalize(4151)).thenReturn(4151);

		assertTrue(resolver.resolve("Abyssal whip").isSuccess());

		when(itemManager.search("Abyssal")).thenReturn(Collections.singletonList(price));
		assertFalse(resolver.resolve("Abyssal").isSuccess());
	}

	@Test
	public void rejectsAmbiguousNamesAndUntradeableIds()
	{
		ItemPrice first = price(1, "Shared name");
		ItemPrice second = price(2, "Shared name");
		when(itemManager.search("Shared name")).thenReturn(Arrays.asList(first, second));
		tradeable(1, "Shared name");
		tradeable(2, "Shared name");
		when(itemManager.canonicalize(1)).thenReturn(1);
		when(itemManager.canonicalize(2)).thenReturn(2);

		assertFalse(resolver.resolve("Shared name").isSuccess());

		ItemComposition untradeable = mock(ItemComposition.class);
		when(untradeable.getName()).thenReturn("Quest item");
		when(itemManager.getItemComposition(3)).thenReturn(untradeable);
		assertFalse(resolver.resolve("3").isSuccess());
	}

	@Test
	public void formatsValidatedItemsAsAStableList()
	{
		BankValueHighlighterFilteredItem beta =
			new BankValueHighlighterFilteredItem(2, 2, "Beta");
		BankValueHighlighterFilteredItem alpha =
			new BankValueHighlighterFilteredItem(1, 1, "Alpha");

		assertEquals("Alpha (1)\nBeta (2)", resolver.format(Arrays.asList(beta, alpha, beta)));
	}

	private void tradeable(int id, String name)
	{
		ItemComposition composition = mock(ItemComposition.class);
		when(composition.isTradeable()).thenReturn(true);
		when(composition.getName()).thenReturn(name);
		when(itemManager.getItemComposition(id)).thenReturn(composition);
	}

	private static ItemPrice price(int id, String name)
	{
		ItemPrice price = mock(ItemPrice.class);
		when(price.getId()).thenReturn(id);
		when(price.getName()).thenReturn(name);
		return price;
	}
}
