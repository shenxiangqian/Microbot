/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import com.google.inject.Inject;

import java.awt.*;

import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.overlay.WidgetItemOverlay;
import net.runelite.client.util.QuantityFormatter;

class BankValueHighlighterOverlay extends WidgetItemOverlay
{
	private static final Color HIGHLIGHT_FILL = new Color(255, 191, 0, 30);
	private static final Color HIGHLIGHT_BORDER = new Color(255, 210, 64, 55);
	private static final Color VALUE_TEXT = Color.WHITE;
	private static final Color VALUE_SHADOW = Color.BLACK;//new Color(0, 0, 0, 220);
	private static final BasicStroke BORDER_STROKE = new BasicStroke(2.0f);
	private static final String COIN_SUFFIX = "";

	private final BankValueHighlighterConfig config;
	private final BankValueHighlighterItemEvaluator evaluator;

	@Inject
	BankValueHighlighterOverlay(BankValueHighlighterConfig config,
		BankValueHighlighterItemEvaluator evaluator)
	{
		this.config = config;
		this.evaluator = evaluator;
		drawAfterLayer(InterfaceID.Bankmain.ITEMS);
		drawAfterLayer(InterfaceID.Bankside.ITEMS);
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		if (isBankInventoryItem(widgetItem) && !config.highlightBankInventory())
		{
			return;
		}

		final long totalValue = evaluator.getHighlightValue(itemId, widgetItem.getQuantity());
		if (totalValue == BankValueHighlighterItemEvaluator.NOT_ELIGIBLE)
		{
			return;
		}

		final Rectangle bounds = widgetItem.getCanvasBounds();
		if (bounds != null)
		{
			renderHighlight(graphics, bounds, totalValue);
		}
	}

	private static boolean isBankInventoryItem(WidgetItem widgetItem)
	{
		Widget widget = widgetItem.getWidget();
		while (widget != null)
		{
			if (widget.getId() == InterfaceID.Bankside.ITEMS)
			{
				return true;
			}
			widget = widget.getParent();
		}
		return false;
	}

	private static void renderHighlight(Graphics2D graphics, Rectangle bounds, long totalValue)
	{
		final Color originalColor = graphics.getColor();
		final Stroke originalStroke = graphics.getStroke();

		graphics.setColor(HIGHLIGHT_FILL);
		graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);

		graphics.setStroke(BORDER_STROKE);
		graphics.setColor(HIGHLIGHT_BORDER);
		graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
		graphics.setStroke(originalStroke);
		final String valueText = QuantityFormatter.quantityToStackSize(totalValue) + COIN_SUFFIX;
		final FontMetrics fontMetrics = graphics.getFontMetrics();
		final int textX = bounds.x + Math.max(1, (bounds.width - fontMetrics.stringWidth(valueText)) / 2);
		final int textY = bounds.y + bounds.height - 3;

		graphics.setColor(VALUE_SHADOW);
		graphics.drawString(valueText, textX + 1, textY + 1);
		graphics.setColor(VALUE_TEXT);
		graphics.drawString(valueText, textX, textY);
		graphics.setColor(originalColor);
	}
}
