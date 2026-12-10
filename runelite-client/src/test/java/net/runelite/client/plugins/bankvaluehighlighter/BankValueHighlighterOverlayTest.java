/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.Arrays;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetItem;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BankValueHighlighterOverlayTest
{
	private BankValueHighlighterConfig config;
	private BankValueHighlighterItemEvaluator evaluator;
	private BankValueHighlighterOverlay overlay;
	private Graphics2D graphics;

	@Before
	public void setUp()
	{
		config = mock(BankValueHighlighterConfig.class);
		evaluator = mock(BankValueHighlighterItemEvaluator.class);
		overlay = new BankValueHighlighterOverlay(config, evaluator);
		graphics = mock(Graphics2D.class);
		when(graphics.getColor()).thenReturn(Color.BLACK);
		when(graphics.getStroke()).thenReturn(new BasicStroke());
		FontMetrics fontMetrics = mock(FontMetrics.class);
		when(fontMetrics.stringWidth(org.mockito.ArgumentMatchers.anyString())).thenReturn(20);
		when(graphics.getFontMetrics()).thenReturn(fontMetrics);
		when(evaluator.getHighlightValue(anyInt(), anyInt()))
			.thenReturn(BankValueHighlighterItemEvaluator.NOT_ELIGIBLE);
	}

	@Test
	public void registersForMainBankAndBankInventoryItems()
	{
		assertEquals(Arrays.asList(InterfaceID.Bankmain.ITEMS, InterfaceID.Bankside.ITEMS),
			overlay.getDrawHooks());
	}

	@Test
	public void bankInventoryHighlightRequiresConfiguration()
	{
		when(config.highlightBankInventory()).thenReturn(false, true);
		when(evaluator.getHighlightValue(1, 2)).thenReturn(100000L);
		Widget bankInventory = mock(Widget.class);
		when(bankInventory.getId()).thenReturn(InterfaceID.Bankside.ITEMS);
		WidgetItem item = new WidgetItem(1, 2, new Rectangle(10, 20, 36, 32), bankInventory, null);

		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics, never()).fillRect(anyInt(), anyInt(), anyInt(), anyInt());
		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics).fillRect(10, 20, 36, 32);
	}

	@Test
	public void recognizesNestedBankInventoryItemWidgets()
	{
		Widget itemWidget = mock(Widget.class);
		Widget bankInventory = mock(Widget.class);
		when(itemWidget.getParent()).thenReturn(bankInventory);
		when(bankInventory.getId()).thenReturn(InterfaceID.Bankside.ITEMS);
		WidgetItem item = new WidgetItem(1, 2, new Rectangle(10, 20, 36, 32), itemWidget, null);

		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics, never()).fillRect(anyInt(), anyInt(), anyInt(), anyInt());
	}

	@Test
	public void highlightsValueEqualToThresholdAndDisplaysTotal()
	{
		when(evaluator.getHighlightValue(1, 2)).thenReturn(100000L);
		WidgetItem item = new WidgetItem(1, 2, new Rectangle(10, 20, 36, 32), null, null);
		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics).fillRect(10, 20, 36, 32);
		verify(graphics).drawRect(10, 20, 35, 31);
		verify(graphics, times(2)).drawString(eq("100K"), anyInt(), anyInt());
	}

	@Test
	public void ignoresStacksBelowThreshold()
	{
		WidgetItem item = new WidgetItem(1, 2, new Rectangle(10, 20, 36, 32), null, null);
		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics, never()).fillRect(anyInt(), anyInt(), anyInt(), anyInt());
		verify(graphics, never()).drawString(org.mockito.ArgumentMatchers.anyString(), anyInt(), anyInt());
	}

	@Test
	public void calculatesLargeStackValuesUsingLongArithmetic()
	{
		when(evaluator.getHighlightValue(1, 2)).thenReturn(3000000000L);
		WidgetItem item = new WidgetItem(1, 2, new Rectangle(10, 20, 36, 32), null, null);
		overlay.renderItemOverlay(graphics, 1, item);
		verify(graphics).fillRect(10, 20, 36, 32);
		verify(graphics, times(2)).drawString(eq("3B"), anyInt(), anyInt());
	}
}
