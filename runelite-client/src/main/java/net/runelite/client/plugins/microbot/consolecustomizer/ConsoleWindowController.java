/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Rectangle;
import java.awt.event.ActionListener;
import javax.inject.Singleton;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.ContainableFrame;

@Singleton
final class ConsoleWindowController
{
	private static final int BUTTON_SEARCH_INTERVAL_MS = 250;
	private static final String SHOW_CONSOLE = "Show console";
	private static final String HIDE_CONSOLE = "Hide console";

	private final ActionListener toggleListener = event -> beforeToggle();
	private Timer buttonSearchTimer;
	private JButton toggleButton;
	private Rectangle boundsBeforeShow;

	void start()
	{
		if (buttonSearchTimer == null)
		{
			buttonSearchTimer = new Timer(
				BUTTON_SEARCH_INTERVAL_MS,
				event -> bindToggleButton());
			buttonSearchTimer.setRepeats(true);
		}
		bindToggleButton();
		buttonSearchTimer.start();
	}

	void stop()
	{
		if (buttonSearchTimer != null)
		{
			buttonSearchTimer.stop();
			buttonSearchTimer = null;
		}
		unbindToggleButton();
		boundsBeforeShow = null;
	}

	private void bindToggleButton()
	{
		ContainableFrame frame = ClientUI.getFrame();
		JButton found = frame == null ? null : findToggleButton(frame);
		if (found == toggleButton)
		{
			return;
		}
		unbindToggleButton();
		toggleButton = found;
		if (toggleButton != null)
		{
			// Swing fires the most recently added listener first, so the pre-show bounds are
			// captured before ClientUI raises the frame's minimum height.
			toggleButton.addActionListener(toggleListener);
		}
	}

	private void unbindToggleButton()
	{
		if (toggleButton != null)
		{
			toggleButton.removeActionListener(toggleListener);
			toggleButton = null;
		}
	}

	private void beforeToggle()
	{
		ContainableFrame frame = ClientUI.getFrame();
		if (frame == null || toggleButton == null)
		{
			return;
		}

		String tooltip = toggleButton.getToolTipText();
		if (SHOW_CONSOLE.equals(tooltip))
		{
			boundsBeforeShow = isNormal(frame)
				? new Rectangle(frame.getBounds())
				: null;
			return;
		}

		if (HIDE_CONSOLE.equals(tooltip))
		{
			Rectangle restoreBounds = boundsBeforeShow;
			boundsBeforeShow = null;
			if (restoreBounds != null)
			{
				SwingUtilities.invokeLater(() -> restoreAfterHide(frame, restoreBounds));
			}
		}
	}

	private void restoreAfterHide(ContainableFrame frame, Rectangle restoreBounds)
	{
		if (!isNormal(frame)
			|| toggleButton == null
			|| !SHOW_CONSOLE.equals(toggleButton.getToolTipText()))
		{
			return;
		}
		frame.setBounds(restoreBounds);
		frame.revalidate();
		frame.repaint();
	}

	private static boolean isNormal(Frame frame)
	{
		return frame.getExtendedState() == Frame.NORMAL;
	}

	static JButton findToggleButton(Component root)
	{
		if (root instanceof JButton)
		{
			JButton button = (JButton) root;
			String tooltip = button.getToolTipText();
			if (SHOW_CONSOLE.equals(tooltip) || HIDE_CONSOLE.equals(tooltip))
			{
				return button;
			}
		}
		if (root instanceof Container)
		{
			for (Component child : ((Container) root).getComponents())
			{
				JButton button = findToggleButton(child);
				if (button != null)
				{
					return button;
				}
			}
		}
		return null;
	}
}
