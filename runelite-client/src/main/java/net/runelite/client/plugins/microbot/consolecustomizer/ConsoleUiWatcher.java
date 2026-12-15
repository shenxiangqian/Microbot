/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** Observes structural changes once a console exists, rather than polling its entire tree. */
final class ConsoleUiWatcher
{
	private static final int DISCOVERY_INTERVAL_MS = 1000;
	private static final int MAX_DISCOVERY_ATTEMPTS = 60;
	private final Set<Container> containers = Collections.newSetFromMap(new IdentityHashMap<>());
	private final ContainerAdapter containerListener = new ContainerAdapter()
	{
		@Override
		public void componentAdded(ContainerEvent event)
		{
			observe(event.getChild());
			queueRefresh();
		}

		@Override
		public void componentRemoved(ContainerEvent event)
		{
			forget(event.getChild());
			queueRefresh();
		}
	};
	private final HierarchyListener hierarchyListener = event ->
	{
		if ((event.getChangeFlags() & (HierarchyEvent.PARENT_CHANGED | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0)
		{
			queueRefresh();
		}
	};
	private Supplier<? extends Component> rootSupplier;
	private Runnable changed;
	private Component root;
	private Timer discoveryTimer;
	private int discoveryAttempts;
	private long generation;
	private boolean running;
	private boolean queued;

	void start(Supplier<? extends Component> supplier, Runnable callback)
	{
		stop();
		running = true;
		rootSupplier = supplier;
		changed = callback;
		refresh();
	}

	void refresh()
	{
		if (!running)
		{
			return;
		}
		Component found = rootSupplier.get();
		if (found != root)
		{
			unbind();
			root = found;
			if (root != null)
			{
				root.addHierarchyListener(hierarchyListener);
				observe(root);
			}
		}
		if (root == null && discoveryTimer == null && discoveryAttempts < MAX_DISCOVERY_ATTEMPTS)
		{
			long expectedGeneration = generation;
			discoveryTimer = new Timer(DISCOVERY_INTERVAL_MS, event ->
			{
				if (running && generation == expectedGeneration)
				{
					discoveryAttempts++;
					refresh();
				}
			});
			discoveryTimer.start();
		}
		if (root != null || discoveryAttempts >= MAX_DISCOVERY_ATTEMPTS)
		{
			stopDiscovery();
		}
		changed.run();
	}

	void stop()
	{
		running = false;
		generation++;
		queued = false;
		stopDiscovery();
		unbind();
		rootSupplier = null;
		changed = null;
		discoveryAttempts = 0;
	}

	private void queueRefresh()
	{
		if (!running || queued)
		{
			return;
		}
		queued = true;
		long expectedGeneration = generation;
		SwingUtilities.invokeLater(() ->
		{
			if (running && generation == expectedGeneration)
			{
				queued = false;
				refresh();
			}
		});
	}

	private void observe(Component component)
	{
		if (component instanceof Container && containers.add((Container) component))
		{
			Container container = (Container) component;
			container.addContainerListener(containerListener);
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
			container.removeContainerListener(containerListener);
			for (Component child : container.getComponents())
			{
				forget(child);
			}
		}
	}

	private void unbind()
	{
		if (root != null)
		{
			root.removeHierarchyListener(hierarchyListener);
		}
		for (Container container : containers)
		{
			container.removeContainerListener(containerListener);
		}
		containers.clear();
		root = null;
	}

	private void stopDiscovery()
	{
		if (discoveryTimer != null)
		{
			discoveryTimer.stop();
			discoveryTimer = null;
		}
	}
}
