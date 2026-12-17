/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;

import java.awt.*;

import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

class BankValueHighlighterOverlay extends WidgetItemOverlay
{
	private static final Color HIGHLIGHT_FILL = new Color(255, 191, 0, 30);
	private static final Color HIGHLIGHT_BORDER = new Color(255, 210, 64, 55);
	private static final Color VALUE_TEXT = Color.WHITE;
	private static final Color VALUE_SHADOW = Color.BLACK;//new Color(0, 0, 0, 220);
	private static final BasicStroke BORDER_STROKE = new BasicStroke(2.0f);

	private final BankValueHighlighterConfig config;
	private final BankValueHighlighterBankValue bankValue;

	@Inject
	BankValueHighlighterOverlay(BankValueHighlighterConfig config,
		BankValueHighlighterBankValue bankValue)
	{
		this.config = config;
		this.bankValue = bankValue;
		drawAfterLayer(InterfaceID.Bankmain.ITEMS);
		drawAfterLayer(InterfaceID.Bankside.ITEMS);
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		if (!bankValue.isBankOpen())
		{
			return;
		}
		if (isBankInventoryItem(widgetItem) && !config.highlightBankInventory())
		{
			return;
		}

		final BankValueHighlighterBankValue.CachedHighlight highlight =
			bankValue.getHighlight(itemId, widgetItem.getQuantity());
		if (highlight == null)
		{
			return;
		}

		final Rectangle bounds = widgetItem.getCanvasBounds();
		if (bounds != null)
		{
			renderHighlight(graphics, bounds, highlight.getText());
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

	private static void renderHighlight(Graphics2D graphics, Rectangle bounds, String valueText)
	{
		final Color originalColor = graphics.getColor();
		final Stroke originalStroke = graphics.getStroke();

		graphics.setColor(HIGHLIGHT_FILL);
		graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);

		graphics.setStroke(BORDER_STROKE);
		graphics.setColor(HIGHLIGHT_BORDER);
		graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
		graphics.setStroke(originalStroke);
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
