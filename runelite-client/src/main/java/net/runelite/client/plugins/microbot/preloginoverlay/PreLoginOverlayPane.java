/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Graphics;
import java.awt.image.BufferedImage;
import javax.swing.JComponent;

final class PreLoginOverlayPane extends JComponent
{
	private BufferedImage frame;

	PreLoginOverlayPane()
	{
		setOpaque(false);
		setFocusable(false);
		setRequestFocusEnabled(false);
	}

	void setFrame(BufferedImage frame)
	{
		this.frame = frame;
		repaint();
	}

	void clearFrame()
	{
		if (frame != null)
		{
			setFrame(null);
		}
	}

	@Override
	protected void paintComponent(Graphics graphics)
	{
		BufferedImage current = frame;
		if (current != null)
		{
			graphics.drawImage(current, 0, 0, getWidth(), getHeight(), null);
		}
	}

	@Override
	public boolean contains(int x, int y)
	{
		return false;
	}
}
