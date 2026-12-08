/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.cloudhider;

import java.awt.Component;
import java.awt.Container;
import java.util.IdentityHashMap;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.ui.MicrobotCloudPanel;
import net.runelite.client.plugins.microbot.ui.MicrobotTopLevelConfigPanel;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Hide Microbot Cloud",
	description = "Removes the Microbot Cloud panel from the Microbot sidebar",
	enabledByDefault = true,
	hidden = true
)
public class MicrobotCloudHiderPlugin extends Plugin
{
	private static final int REFRESH_INTERVAL_MS = 500;

	@Inject
	private Provider<MicrobotTopLevelConfigPanel> topLevelPanelProvider;

	private final Map<MicrobotCloudPanel, RemovedPanel> removedPanels = new IdentityHashMap<>();
	private Timer refreshTimer;
	private volatile boolean running;

	@Override
	protected void startUp()
	{
		running = true;
		SwingUtilities.invokeLater(this::startRefreshTimer);
	}

	@Override
	protected void shutDown()
	{
		running = false;
		SwingUtilities.invokeLater(this::stopRefreshTimer);
	}

	private void startRefreshTimer()
	{
		if (!running)
		{
			return;
		}

		if (refreshTimer == null)
		{
			refreshTimer = new Timer(REFRESH_INTERVAL_MS, event -> removeCloudPanel());
			refreshTimer.setCoalesce(true);
		}

		removeCloudPanel();
		refreshTimer.start();
	}

	private void stopRefreshTimer()
	{
		if (refreshTimer != null)
		{
			refreshTimer.stop();
			refreshTimer = null;
		}

		restoreCloudPanels();
	}

	private void removeCloudPanel()
	{
		if (!running)
		{
			return;
		}

		MicrobotTopLevelConfigPanel topLevelPanel = topLevelPanelProvider.get();
		MicrobotCloudPanel cloudPanel = findCloudPanel(topLevelPanel);
		if (cloudPanel == null)
		{
			return;
		}

		Container parent = cloudPanel.getParent();
		if (parent == null)
		{
			return;
		}

		RemovedPanel removedPanel = removedPanels.get(cloudPanel);
		if (removedPanel == null)
		{
			removedPanel = new RemovedPanel(parent, parent.getComponentZOrder(cloudPanel));
			removedPanels.put(cloudPanel, removedPanel);
		}

		parent.remove(cloudPanel);
		cloudPanel.setVisible(false);
		parent.revalidate();
		parent.repaint();
	}

	private void restoreCloudPanels()
	{
		for (Map.Entry<MicrobotCloudPanel, RemovedPanel> entry : removedPanels.entrySet())
		{
			MicrobotCloudPanel cloudPanel = entry.getKey();
			RemovedPanel removedPanel = entry.getValue();
			Container currentParent = cloudPanel.getParent();

			if (currentParent == null)
			{
				int index = Math.min(removedPanel.index, removedPanel.parent.getComponentCount());
				removedPanel.parent.add(cloudPanel, index);
			}

			cloudPanel.setVisible(true);
			removedPanel.parent.revalidate();
			removedPanel.parent.repaint();
		}

		removedPanels.clear();
	}

	private static MicrobotCloudPanel findCloudPanel(Component component)
	{
		if (component instanceof MicrobotCloudPanel)
		{
			return (MicrobotCloudPanel) component;
		}

		if (!(component instanceof Container))
		{
			return null;
		}

		for (Component child : ((Container) component).getComponents())
		{
			MicrobotCloudPanel cloudPanel = findCloudPanel(child);
			if (cloudPanel != null)
			{
				return cloudPanel;
			}
		}

		return null;
	}

	private static final class RemovedPanel
	{
		private final Container parent;
		private final int index;

		private RemovedPanel(Container parent, int index)
		{
			this.parent = parent;
			this.index = Math.max(index, 0);
		}
	}
}
