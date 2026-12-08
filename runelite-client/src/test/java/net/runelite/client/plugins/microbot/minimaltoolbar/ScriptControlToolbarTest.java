/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScriptControlToolbarTest
{
	@Test
	public void followsScriptControlStateTransitions() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			ScriptControlToolbar toolbar = new ScriptControlToolbar();
			JPanel panel = toolbar.getComponent();
			AtomicInteger starts = new AtomicInteger();
			AtomicInteger pauses = new AtomicInteger();
			AtomicInteger resumes = new AtomicInteger();
			AtomicInteger stops = new AtomicInteger();
			AtomicInteger restarts = new AtomicInteger();
			toolbar.setStartAction(starts::incrementAndGet);
			toolbar.setPauseAction(pauses::incrementAndGet);
			toolbar.setResumeAction(resumes::incrementAndGet);
			toolbar.setStopAction(stops::incrementAndGet);
			toolbar.setRestartAction(restarts::incrementAndGet);

			assertEquals(ScriptControlState.IDLE, toolbar.getState());
			assertFalse(toolbar.hasStartedSuccessfully());
			assertButtons(panel, "Start script");
			int startIconSignature = iconSignature(
				findButton(panel, "Start script"));

			click(panel, "Start script");
			assertEquals(1, starts.get());
			assertEquals(ScriptControlState.IDLE, toolbar.getState());
			toolbar.onStartSucceeded();
			assertEquals(ScriptControlState.RUNNING, toolbar.getState());
			assertTrue(toolbar.hasStartedSuccessfully());
			assertButtons(
				panel,
				"Restart script",
				"Pause script",
				"Stop script");

			click(panel, "Pause script");
			assertEquals(1, pauses.get());
			assertEquals(ScriptControlState.RUNNING, toolbar.getState());
			toolbar.onPauseSucceeded();
			assertEquals(ScriptControlState.PAUSED, toolbar.getState());
			assertButtons(
				panel,
				"Restart script",
				"Resume script",
				"Stop script");
			assertFalse(startIconSignature == iconSignature(
				findButton(panel, "Resume script")));

			click(panel, "Resume script");
			assertEquals(1, resumes.get());
			assertEquals(ScriptControlState.PAUSED, toolbar.getState());
			toolbar.onResumeSucceeded();
			assertEquals(ScriptControlState.RUNNING, toolbar.getState());
			assertButtons(
				panel,
				"Restart script",
				"Pause script",
				"Stop script");

			click(panel, "Stop script");
			assertEquals(1, stops.get());
			assertEquals(ScriptControlState.RUNNING, toolbar.getState());
			toolbar.onStopSucceeded();
			assertEquals(ScriptControlState.IDLE, toolbar.getState());
			assertTrue(toolbar.hasStartedSuccessfully());
			assertButtons(panel, "Restart script", "Start script");

			click(panel, "Restart script");
			assertEquals(1, restarts.get());
			assertEquals(ScriptControlState.IDLE, toolbar.getState());
			toolbar.onRestartSucceeded();
			assertEquals(ScriptControlState.RUNNING, toolbar.getState());
			assertButtons(
				panel,
				"Restart script",
				"Pause script",
				"Stop script");
		});
	}

	@Test
	public void disablesButtonsDuringTransitions() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			ScriptControlToolbar toolbar = new ScriptControlToolbar();
			JPanel panel = toolbar.getComponent();
			toolbar.onStartSucceeded();
			toolbar.setTransitioning(true);

			for (Component component : panel.getComponents())
			{
				assertFalse(component.isEnabled());
			}

			toolbar.setTransitioning(false);
			for (Component component : panel.getComponents())
			{
				assertTrue(component.isEnabled());
			}
		});
	}

	private static void assertButtons(
		JPanel panel,
		String... tooltips)
	{
		assertEquals(tooltips.length, panel.getComponentCount());
		for (int i = 0; i < tooltips.length; i++)
		{
			Component component = panel.getComponent(i);
			assertTrue(component instanceof JButton);
			JButton button = (JButton) component;
			assertEquals(tooltips[i], button.getToolTipText());
		}
	}

	private static void click(JPanel panel, String tooltip)
	{
		JButton button = findButton(panel, tooltip);
		if (button.getActionListeners().length > 0)
		{
			button.doClick();
		}
	}

	private static JButton findButton(JPanel panel, String tooltip)
	{
		for (Component component : panel.getComponents())
		{
			JButton button = (JButton) component;
			if (tooltip.equals(button.getToolTipText()))
			{
				return button;
			}
		}
		throw new AssertionError("Button not found: " + tooltip);
	}

	private static int iconSignature(JButton button)
	{
		BufferedImage image = (BufferedImage)
			((ImageIcon) button.getIcon()).getImage();
		int[] pixels = image.getRGB(
			0,
			0,
			image.getWidth(),
			image.getHeight(),
			null,
			0,
			image.getWidth());
		return Arrays.hashCode(pixels);
	}
}
