/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.inject.Singleton;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.util.SwingUtil;

@Singleton
public class ScriptControlToolbar
{
	private static final int ICON_SIZE = 16;
	private static final Dimension BUTTON_SIZE = new Dimension(23, 23);
	private static final Color ICON_COLOR = new Color(220, 220, 220);

	private volatile ScriptControlState state = ScriptControlState.IDLE;
	private volatile boolean startedSuccessfully;
	private volatile Runnable startAction = () -> { };
	private volatile Runnable pauseAction = () -> { };
	private volatile Runnable resumeAction = () -> { };
	private volatile Runnable stopAction = () -> { };
	private volatile Runnable restartAction = () -> { };
	private boolean transitioning;

	private JPanel panel;
	private JButton restartButton;
	private JButton stateButton;
	private JButton stopButton;

	public JPanel getComponent()
	{
		requireEventDispatchThread();
		if (panel == null)
		{
			createComponents();
		}
		return panel;
	}

	public ScriptControlState getState()
	{
		return state;
	}

	public boolean hasStartedSuccessfully()
	{
		return startedSuccessfully;
	}

	public void setStartAction(Runnable startAction)
	{
		this.startAction = startAction == null ? () -> { } : startAction;
	}

	public void setPauseAction(Runnable pauseAction)
	{
		this.pauseAction = pauseAction == null ? () -> { } : pauseAction;
	}

	public void setResumeAction(Runnable resumeAction)
	{
		this.resumeAction = resumeAction == null ? () -> { } : resumeAction;
	}

	public void setStopAction(Runnable stopAction)
	{
		this.stopAction = stopAction == null ? () -> { } : stopAction;
	}

	public void setRestartAction(Runnable restartAction)
	{
		this.restartAction = restartAction == null ? () -> { } : restartAction;
	}

	public void setTransitioning(boolean transitioning)
	{
		Runnable update = () ->
		{
			this.transitioning = transitioning;
			updateButtonEnabledStates();
		};
		if (SwingUtilities.isEventDispatchThread())
		{
			update.run();
		}
		else
		{
			SwingUtilities.invokeLater(update);
		}
	}

	public void onStartSucceeded()
	{
		setState(ScriptControlState.RUNNING, true);
	}

	public void onPauseSucceeded()
	{
		setState(ScriptControlState.PAUSED, false);
	}

	public void onResumeSucceeded()
	{
		setState(ScriptControlState.RUNNING, false);
	}

	public void onStopSucceeded()
	{
		setState(ScriptControlState.IDLE, false);
	}

	public void onRestartSucceeded()
	{
		setState(ScriptControlState.RUNNING, true);
	}

	private void setState(
		ScriptControlState newState,
		boolean markStartedSuccessfully)
	{
		Runnable update = () ->
		{
			state = newState;
			if (markStartedSuccessfully)
			{
				startedSuccessfully = true;
			}
			refreshComponents();
		};

		if (SwingUtilities.isEventDispatchThread())
		{
			update.run();
		}
		else
		{
			SwingUtilities.invokeLater(update);
		}
	}

	private void createComponents()
	{
		panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		panel.setOpaque(false);

		restartButton = createButton(
			createRestartIcon(),
			"Restart script");
		restartButton.addActionListener(event -> restartAction.run());
		stateButton = createButton(
			createPlayIcon(),
			"Start script");
		stateButton.addActionListener(event -> handleStateButtonClick());
		stopButton = createButton(
			createStopIcon(),
			"Stop script");
		stopButton.addActionListener(event -> stopAction.run());
		refreshComponents();
	}

	private void handleStateButtonClick()
	{
		switch (state)
		{
			case RUNNING:
				pauseAction.run();
				break;
			case PAUSED:
				resumeAction.run();
				break;
			case IDLE:
			default:
				startAction.run();
				break;
		}
	}

	private void refreshComponents()
	{
		if (panel == null)
		{
			return;
		}

		panel.removeAll();
		if (startedSuccessfully)
		{
			panel.add(restartButton);
		}

		switch (state)
		{
			case RUNNING:
				stateButton.setIcon(new ImageIcon(createPauseIcon()));
				stateButton.setToolTipText("Pause script");
				break;
			case PAUSED:
				stateButton.setIcon(new ImageIcon(createResumeIcon()));
				stateButton.setToolTipText("Resume script");
				break;
			case IDLE:
			default:
				stateButton.setIcon(new ImageIcon(createPlayIcon()));
				stateButton.setToolTipText("Start script");
				break;
		}
		panel.add(stateButton);

		if (state != ScriptControlState.IDLE)
		{
			panel.add(stopButton);
		}

		updateButtonEnabledStates();
		panel.revalidate();
		panel.repaint();
		if (panel.getParent() != null)
		{
			panel.getParent().setMaximumSize(
				panel.getParent().getPreferredSize());
			panel.getParent().revalidate();
			panel.getParent().repaint();
		}
	}

	private void updateButtonEnabledStates()
	{
		if (stateButton == null)
		{
			return;
		}
		boolean enabled = !transitioning;
		stateButton.setEnabled(enabled);
		restartButton.setEnabled(enabled);
		stopButton.setEnabled(enabled);
	}

	private static JButton createButton(
		BufferedImage icon,
		String tooltip)
	{
		JButton button = new JButton(new ImageIcon(icon));
		SwingUtil.removeButtonDecorations(button);
		button.setToolTipText(tooltip);
		button.setFocusable(false);
		button.setPreferredSize(BUTTON_SIZE);
		button.setMinimumSize(BUTTON_SIZE);
		button.setMaximumSize(BUTTON_SIZE);
		return button;
	}

	private static BufferedImage createPlayIcon()
	{
		BufferedImage image = createImage();
		Graphics2D graphics = image.createGraphics();
		configureGraphics(graphics);
		graphics.fillPolygon(
			new int[]{4, 4, 13},
			new int[]{2, 14, 8},
			3);
		graphics.dispose();
		return image;
	}

	private static BufferedImage createPauseIcon()
	{
		BufferedImage image = createImage();
		Graphics2D graphics = image.createGraphics();
		configureGraphics(graphics);
		graphics.fillRect(3, 2, 4, 12);
		graphics.fillRect(10, 2, 4, 12);
		graphics.dispose();
		return image;
	}

	private static BufferedImage createResumeIcon()
	{
		BufferedImage image = createImage();
		Graphics2D graphics = image.createGraphics();
		configureGraphics(graphics);
		graphics.fillPolygon(
			new int[]{3, 3, 11},
			new int[]{2, 14, 8},
			3);
		graphics.fillRect(13, 2, 2, 12);
		graphics.dispose();
		return image;
	}

	private static BufferedImage createStopIcon()
	{
		BufferedImage image = createImage();
		Graphics2D graphics = image.createGraphics();
		configureGraphics(graphics);
		graphics.fillRect(3, 3, 10, 10);
		graphics.dispose();
		return image;
	}

	private static BufferedImage createRestartIcon()
	{
		BufferedImage image = createImage();
		Graphics2D graphics = image.createGraphics();
		configureGraphics(graphics);
		graphics.setStroke(new BasicStroke(
			2.0f,
			BasicStroke.CAP_ROUND,
			BasicStroke.JOIN_ROUND));
		graphics.drawArc(2, 2, 11, 11, 35, 285);
		graphics.fillPolygon(
			new int[]{10, 14, 13},
			new int[]{2, 3, 7},
			3);
		graphics.dispose();
		return image;
	}

	private static BufferedImage createImage()
	{
		return new BufferedImage(
			ICON_SIZE,
			ICON_SIZE,
			BufferedImage.TYPE_INT_ARGB);
	}

	private static void configureGraphics(Graphics2D graphics)
	{
		graphics.setRenderingHint(
			RenderingHints.KEY_ANTIALIASING,
			RenderingHints.VALUE_ANTIALIAS_ON);
		graphics.setColor(ICON_COLOR);
	}

	private static void requireEventDispatchThread()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException(
				"Script control toolbar must be created on the EDT");
		}
	}
}
