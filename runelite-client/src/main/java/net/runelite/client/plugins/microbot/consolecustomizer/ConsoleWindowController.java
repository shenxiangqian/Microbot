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
import java.util.function.Supplier;
import javax.inject.Singleton;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.ContainableFrame;

@Singleton
final class ConsoleWindowController
{
	private static final String SHOW_CONSOLE = "Show console";
	private static final String HIDE_CONSOLE = "Hide console";

	private final ActionListener toggleListener = event -> beforeToggle();
	private final ConsoleUiWatcher uiWatcher = new ConsoleUiWatcher();
	private final Supplier<? extends ContainableFrame> frameSupplier;
	private final Supplier<? extends Component> rootSupplier;
	private JButton toggleButton;
	private ContainableFrame toggleFrame;
	private Rectangle boundsBeforeShow;
	private ContainableFrame boundsFrame;
	private long generation;
	private boolean running;

	ConsoleWindowController()
	{
		this(ClientUI::getFrame, ClientUI::getFrame);
	}

	ConsoleWindowController(Supplier<? extends ContainableFrame> frameSupplier,
		Supplier<? extends Component> rootSupplier)
	{
		this.frameSupplier = frameSupplier;
		this.rootSupplier = rootSupplier;
	}

	void start()
	{
		if (!running)
		{
			running = true;
			generation++;
			uiWatcher.start(rootSupplier, this::bindToggleButton);
		}
	}

	void stop()
	{
		running = false;
		generation++;
		uiWatcher.stop();
		unbindToggleButton();
		boundsBeforeShow = null;
		boundsFrame = null;
	}

	private void bindToggleButton()
	{
		ContainableFrame frame = frameSupplier.get();
		Component root = rootSupplier.get();
		if (!running)
		{
			return;
		}
		if (boundsFrame != null && frame != null && boundsFrame != frame)
		{
			boundsBeforeShow = null;
			boundsFrame = null;
		}
		if (toggleButton != null && frame == toggleFrame && root != null
			&& SwingUtilities.isDescendingFrom(toggleButton, root))
		{
			return;
		}
		JButton found = frame == null || root == null ? null : findToggleButton(root);
		if (found == toggleButton && frame == toggleFrame)
		{
			return;
		}
		unbindToggleButton();
		toggleButton = found;
		toggleFrame = frame;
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
		toggleFrame = null;
	}

	private void beforeToggle()
	{
		ContainableFrame frame = frameSupplier.get();
		if (!running || frame == null || toggleButton == null)
		{
			return;
		}

		String tooltip = toggleButton.getToolTipText();
		if (SHOW_CONSOLE.equals(tooltip))
		{
			boundsBeforeShow = isNormal(frame)
				? new Rectangle(frame.getBounds())
				: null;
			boundsFrame = boundsBeforeShow == null ? null : frame;
			return;
		}

		if (HIDE_CONSOLE.equals(tooltip))
		{
			Rectangle restoreBounds = boundsFrame == frame ? boundsBeforeShow : null;
			boundsBeforeShow = null;
			boundsFrame = null;
			if (restoreBounds != null)
			{
				long expectedGeneration = generation;
				JButton button = toggleButton;
				SwingUtilities.invokeLater(() ->
				{
					if (running && generation == expectedGeneration && toggleButton == button)
					{
						restoreAfterHide(frame, restoreBounds);
					}
				});
			}
		}
	}

	private void restoreAfterHide(ContainableFrame frame, Rectangle restoreBounds)
	{
		if (frameSupplier.get() != frame || !isNormal(frame)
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
