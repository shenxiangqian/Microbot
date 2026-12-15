/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import java.awt.Color;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import javax.swing.JTextArea;
import javax.swing.plaf.basic.BasicTextAreaUI;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.Segment;
import javax.swing.text.Utilities;
import javax.swing.text.View;
import javax.swing.text.WrappedPlainView;
import net.runelite.client.ui.ColorScheme;

final class ColoredConsoleTextAreaUI extends BasicTextAreaUI
{
	private final ConsoleLogColorRegistry colorRegistry;

	ColoredConsoleTextAreaUI(ConsoleLogColorRegistry colorRegistry)
	{
		this.colorRegistry = colorRegistry;
	}

	@Override
	public View create(Element element)
	{
		if (getComponent() instanceof JTextArea)
		{
			JTextArea textArea = (JTextArea) getComponent();
			if (textArea.getLineWrap())
			{
				return new ColoredWrappedPlainView(
					element,
					textArea.getWrapStyleWord(),
					colorRegistry);
			}
		}
		return super.create(element);
	}

	static Color colorFor(Level level, Color defaultColor)
	{
		if (level == Level.TRACE || level == Level.DEBUG)
		{
			return ColorScheme.LIGHT_GRAY_COLOR;
		}
		if (level == Level.WARN)
		{
			return ColorScheme.PROGRESS_INPROGRESS_COLOR;
		}
		if (level == Level.ERROR)
		{
			return ColorScheme.PROGRESS_ERROR_COLOR;
		}
		return defaultColor;
	}

	private static final class ColoredWrappedPlainView extends WrappedPlainView
	{
		private final ConsoleLogColorRegistry colorRegistry;

		private ColoredWrappedPlainView(
			Element element,
			boolean wordWrap,
			ConsoleLogColorRegistry colorRegistry)
		{
			super(element, wordWrap);
			this.colorRegistry = colorRegistry;
		}

		@Override
		protected float drawUnselectedText(
			Graphics2D graphics,
			float x,
			float y,
			int start,
			int end) throws BadLocationException
		{
			return drawColoredText(graphics, x, y, start, end);
		}

		@Override
		protected int drawUnselectedText(
			Graphics graphics,
			int x,
			int y,
			int start,
			int end) throws BadLocationException
		{
			return (int) drawColoredText(graphics, x, y, start, end);
		}

		private float drawColoredText(
			Graphics graphics,
			float x,
			float y,
			int start,
			int end) throws BadLocationException
		{
			float nextX = x;
			int offset = start;
			Segment text = getLineBuffer();
			while (offset < end)
			{
				ConsoleLogColorRegistry.ColorSegment segment =
					colorRegistry.segmentAt(offset, end);
				graphics.setColor(colorFor(
					segment.getLevel(),
					defaultColor()));
				int segmentEnd = Math.max(offset + 1, segment.getEnd());
				getDocument().getText(offset, segmentEnd - offset, text);
				// WrappedPlainView.drawUnselectedText resets the foreground color.
				// Draw directly, retaining this view's tab stops and document offsets.
				if (graphics instanceof Graphics2D)
				{
					nextX = Utilities.drawTabbedText(text, nextX, y, (Graphics2D) graphics, this, offset);
				}
				else
				{
					nextX = Utilities.drawTabbedText(text, (int) nextX, (int) y, graphics, this, offset);
				}
				offset = segmentEnd;
			}
			return nextX;
		}

		private Color defaultColor()
		{
			Container container = getContainer();
			return container == null ? Color.BLACK : container.getForeground();
		}
	}
}
