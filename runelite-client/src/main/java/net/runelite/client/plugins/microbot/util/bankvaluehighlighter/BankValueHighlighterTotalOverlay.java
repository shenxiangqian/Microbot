/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

class BankValueHighlighterTotalOverlay extends Overlay
{
	private static final int HORIZONTAL_PADDING = 6;
	private static final int VERTICAL_PADDING = 2;
	private static final int INPUT_RIGHT_MARGIN = 4;
	private static final Color BACKGROUND = new Color(20, 20, 20, 210);
	private static final Color AMOUNT_COLOR = new Color(255, 210, 64);

	private final Client client;
	private final BankValueHighlighterConfig config;
	private final BankValueHighlighterBankValue bankValue;
	private String measuredAmount;
	private FontMetrics measuredMetrics;
	private Dimension measuredSize;

	@Inject
	BankValueHighlighterTotalOverlay(Client client, BankValueHighlighterConfig config,
		BankValueHighlighterBankValue bankValue)
	{
		this.client = client;
		this.config = config;
		this.bankValue = bankValue;
		setPosition(OverlayPosition.DYNAMIC);
		setMovable(true);
		setSnappable(false);
		setResizable(false);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.showBankValuePanel() || client.getGameState() != GameState.LOGGED_IN
			|| !bankValue.isKnown())
		{
			return null;
		}
		final boolean bankOpen = bankValue.isBankOpen();
		if (!bankOpen && !config.keepBankValuePanelVisible())
		{
			return null;
		}

		final String amount = bankValue.getTotalText();
		if (amount.isEmpty())
		{
			return null;
		}
		final FontMetrics metrics = graphics.getFontMetrics();
		if (!amount.equals(measuredAmount) || metrics != measuredMetrics)
		{
			measuredAmount = amount;
			measuredMetrics = metrics;
			measuredSize = new Dimension(metrics.stringWidth(amount) + HORIZONTAL_PADDING * 2,
				metrics.getHeight() + VERTICAL_PADDING * 2);
		}
		final int width = measuredSize.width;
		final int height = measuredSize.height;
		final Rectangle bounds = getBounds();
		int x = bounds.x;
		int y = bounds.y;
		if (getPreferredLocation() == null)
		{
			final Rectangle input = visibleBounds(InterfaceID.Chatbox.INPUT);
			if (input == null)
			{
				return null;
			}
			x = input.x + Math.max(0, input.width - width - INPUT_RIGHT_MARGIN);
			y = input.y + (input.height - height) / 2;
			final Dimension canvas = client.getRealDimensions();
			if (canvas != null)
			{
				x = Math.max(0, Math.min(x, Math.max(0, canvas.width - width)));
				y = Math.max(0, Math.min(y, Math.max(0, canvas.height - height)));
			}
		}

		// OverlayRenderer translates to the previous bounds before calling render. Keep the
		// drawing and drag bounds aligned with the current input widget in this frame.
		final int offsetX = x - bounds.x;
		final int offsetY = y - bounds.y;
		bounds.setLocation(x, y);
		final Color originalColor = graphics.getColor();
		graphics.translate(offsetX, offsetY);
		try
		{
			graphics.setColor(BACKGROUND);
			graphics.fillRoundRect(0, 0, width, height, 4, 4);
			final int baseline = VERTICAL_PADDING + metrics.getAscent();
			graphics.setColor(Color.BLACK);
			graphics.drawString(amount, HORIZONTAL_PADDING + 1, baseline + 1);
			graphics.setColor(AMOUNT_COLOR);
			graphics.drawString(amount, HORIZONTAL_PADDING, baseline);
		}
		finally
		{
			graphics.translate(-offsetX, -offsetY);
			graphics.setColor(originalColor);
		}
		return measuredSize;
	}

	private Rectangle visibleBounds(int component)
	{
		final Widget widget = client.getWidget(component);
		if (widget == null || widget.isHidden())
		{
			return null;
		}
		final Rectangle bounds = widget.getBounds();
		return bounds == null || bounds.isEmpty() ? null : bounds;
	}
}
