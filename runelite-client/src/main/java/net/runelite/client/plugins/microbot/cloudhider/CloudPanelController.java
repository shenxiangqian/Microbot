/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.cloudhider;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.SwingUtilities;

/** Discovers once, then inspects only newly added subtrees. All operations run on the EDT. */
final class CloudPanelController
{
	private final Predicate<Component> cloudPanel;
	private final Set<Container> containers = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Set<Component> pending = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<Component, RemovedPanel> removed = new IdentityHashMap<>();
	private final ContainerAdapter listener = new ContainerAdapter()
	{
		@Override
		public void componentAdded(ContainerEvent event)
		{
			observe(event.getChild());
		}

		@Override
		public void componentRemoved(ContainerEvent event)
		{
			forget(event.getChild());
		}
	};
	private Component root;
	private long generation;

	CloudPanelController(Predicate<Component> cloudPanel)
	{
		this.cloudPanel = cloudPanel;
	}

	void start(Component root)
	{
		stop();
		this.root = root;
		if (root != null)
		{
			observe(root);
		}
	}

	void stop()
	{
		generation++;
		root = null;
		pending.clear();
		for (Container container : containers)
		{
			container.removeContainerListener(listener);
		}
		containers.clear();
		ArrayList<Map.Entry<Component, RemovedPanel>> restoreOrder = new ArrayList<>(removed.entrySet());
		restoreOrder.sort(Comparator.comparingInt(entry -> entry.getValue().index));
		for (Map.Entry<Component, RemovedPanel> entry : restoreOrder)
		{
			Component component = entry.getKey();
			RemovedPanel previous = entry.getValue();
			if (component.getParent() == null)
			{
				previous.parent.add(component, Math.min(previous.index, previous.parent.getComponentCount()));
			}
			component.setVisible(previous.visible);
			previous.parent.revalidate();
			previous.parent.repaint();
		}
		removed.clear();
	}

	private void observe(Component component)
	{
		if (cloudPanel.test(component))
		{
			hideLater(component);
			return;
		}
		if (component instanceof Container && containers.add((Container) component))
		{
			Container container = (Container) component;
			container.addContainerListener(listener);
			for (Component child : container.getComponents())
			{
				observe(child);
			}
		}
	}

	private void forget(Component component)
	{
		if (component instanceof Container && containers.remove(component))
		{
			Container container = (Container) component;
			container.removeContainerListener(listener);
			for (Component child : container.getComponents())
			{
				forget(child);
			}
		}
	}

	private void hideLater(Component component)
	{
		if (!pending.add(component))
		{
			return;
		}
		long expectedGeneration = generation;
		Container expectedParent = component.getParent();
		int originalIndex = expectedParent == null ? 0 : expectedParent.getComponentZOrder(component);
		SwingUtilities.invokeLater(() ->
		{
			if (generation != expectedGeneration)
			{
				return;
			}
			pending.remove(component);
			Container parent = component.getParent();
			if (root == null || parent == null || !SwingUtilities.isDescendingFrom(component, root))
			{
				return;
			}
			RemovedPanel original = removed.get(component);
			boolean visible = original == null ? component.isVisible() : original.visible;
			int index = parent == expectedParent ? originalIndex : parent.getComponentZOrder(component);
			removed.put(component, new RemovedPanel(parent, index, visible));
			parent.remove(component);
			component.setVisible(false);
			parent.revalidate();
			parent.repaint();
		});
	}

	private static final class RemovedPanel
	{
		private final Container parent;
		private final int index;
		private final boolean visible;

		private RemovedPanel(Container parent, int index, boolean visible)
		{
			this.parent = parent;
			this.index = Math.max(index, 0);
			this.visible = visible;
		}
	}
}
