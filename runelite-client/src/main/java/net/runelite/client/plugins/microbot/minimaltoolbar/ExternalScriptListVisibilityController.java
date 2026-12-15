/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ContainerEvent;
import java.awt.event.ContainerListener;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Function;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

final class ExternalScriptListVisibilityController
{
	private static final String PLUGIN_LIST_ITEM_CLASS =
		"net.runelite.client.plugins.microbot.ui.MicrobotPluginListItem";

	private final Function<Component, Plugin> pluginResolver;
	private final Set<Component> observedComponents =
		Collections.newSetFromMap(new IdentityHashMap<>());
	private final Set<Container> observedContainers =
		Collections.newSetFromMap(new IdentityHashMap<>());
	private final Set<Component> pendingDetachments =
		Collections.newSetFromMap(new IdentityHashMap<>());
	private final ContainerListener containerListener = new ContainerListener()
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

	ExternalScriptListVisibilityController()
	{
		this(ExternalScriptListVisibilityController::resolvePlugin);
	}

	ExternalScriptListVisibilityController(
		Function<Component, Plugin> pluginResolver)
	{
		this.pluginResolver = pluginResolver;
	}

	void start(Component root)
	{
		requireEventDispatchThread();
		if (this.root == root)
		{
			return;
		}
		stop();
		this.root = root;
		observe(root);
	}

	void stop()
	{
		requireEventDispatchThread();
		generation++;
		root = null;
		for (Container container : observedContainers)
		{
			container.removeContainerListener(containerListener);
		}
		observedContainers.clear();
		observedComponents.clear();
		pendingDetachments.clear();
	}

	static boolean shouldHide(Plugin plugin)
	{
		if (plugin == null)
		{
			return false;
		}
		PluginDescriptor descriptor =
			plugin.getClass().getAnnotation(PluginDescriptor.class);
		return descriptor != null && descriptor.isExternal();
	}

	private void observe(Component component)
	{
		if (component == null || !observedComponents.add(component))
		{
			return;
		}
		Plugin plugin = pluginResolver.apply(component);
		if (shouldHide(plugin))
		{
			hide(component);
			// A row owns an immutable plugin descriptor. Its inner controls cannot
			// change its eligibility, and will be detached together with the row.
			return;
		}

		if (!(component instanceof Container))
		{
			return;
		}
		Container container = (Container) component;
		if (observedContainers.add(container))
		{
			container.addContainerListener(containerListener);
		}
		for (Component child : container.getComponents())
		{
			observe(child);
		}
	}

	private void forget(Component component)
	{
		observedComponents.remove(component);
		pendingDetachments.remove(component);
		if (!(component instanceof Container))
		{
			return;
		}
		Container container = (Container) component;
		if (observedContainers.remove(container))
		{
			container.removeContainerListener(containerListener);
		}
		for (Component child : container.getComponents())
		{
			forget(child);
		}
	}

	private void hide(Component component)
	{
		Container parent = component.getParent();
		if (parent == null || !pendingDetachments.add(component))
		{
			return;
		}

		long requestedGeneration = generation;
		SwingUtilities.invokeLater(() ->
		{
			if (requestedGeneration != generation)
			{
				return;
			}
			pendingDetachments.remove(component);
			if (root == null
				|| component.getParent() != parent
				|| !SwingUtilities.isDescendingFrom(component, root)
				|| !shouldHide(pluginResolver.apply(component)))
			{
				return;
			}
			parent.remove(component);
			parent.revalidate();
			parent.repaint();
		});
	}

	private static Plugin resolvePlugin(Component component)
	{
		if (!PLUGIN_LIST_ITEM_CLASS.equals(component.getClass().getName()))
		{
			return null;
		}
		try
		{
			Method getPluginConfig = component.getClass()
				.getDeclaredMethod("getPluginConfig");
			getPluginConfig.setAccessible(true);
			Object pluginConfig = getPluginConfig.invoke(component);
			if (pluginConfig == null)
			{
				return null;
			}
			Method getPlugin = pluginConfig.getClass().getMethod("getPlugin");
			Object plugin = getPlugin.invoke(pluginConfig);
			return plugin instanceof Plugin ? (Plugin) plugin : null;
		}
		catch (NoSuchMethodException
			| IllegalAccessException
			| InvocationTargetException ex)
		{
			return null;
		}
	}

	private static void requireEventDispatchThread()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException(
				"External script list visibility must run on the EDT");
		}
	}
}
