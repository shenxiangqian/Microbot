/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

final class ToolbarVisibilityController
{
	private static final int MAX_TOOLBAR_ACTIONS = 100;
	private static final int MAX_TOOLBAR_HEIGHT = 160;
	private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private final Map<Component, RemovedComponent> removedComponents =
		new IdentityHashMap<>();

	private final Component leadingComponent;
	private Container currentToolbar;
	private boolean currentToolbarUsesRegistry;

	ToolbarVisibilityController()
	{
		this(null);
	}

	ToolbarVisibilityController(Component leadingComponent)
	{
		this.leadingComponent = leadingComponent;
	}

	void apply(Component root)
	{
		requireEventDispatchThread();

		List<Component> components = collectComponents(root);
		Component inputAction = findAction(components, true);
		Component logsAction = findAction(components, false);
		if (inputAction == null || logsAction == null)
		{
			return;
		}

		Container toolbar = findCommonAncestor(inputAction, logsAction);
		if (!isSafeToolbar(root, toolbar))
		{
			return;
		}

		if (currentToolbar != null && currentToolbar != toolbar)
		{
			restore();
		}
		currentToolbar = toolbar;

		List<Component> registeredComponents = getRegisteredComponents(toolbar);
		if (registeredComponents != null)
		{
			currentToolbarUsesRegistry = true;
			List<Component> allowedComponents =
				filterAllowedComponents(registeredComponents);
			addLeadingComponent(allowedComponents);
			rebuildToolbar(toolbar, allowedComponents);
			return;
		}

		currentToolbarUsesRegistry = false;
		attachLeadingComponent(toolbar);
		Set<Component> actionComponents = collectActionComponents(toolbar);
		for (Component component : actionComponents)
		{
			if (containsAllowedLabel(component)
				|| isLeadingComponent(component))
			{
				restoreComponent(component);
			}
			else
			{
				hideComponent(component);
			}
		}

		revalidateToolbar(toolbar);
	}

	void restore()
	{
		requireEventDispatchThread();

		if (currentToolbar != null && currentToolbarUsesRegistry)
		{
			List<Component> registeredComponents =
				getRegisteredComponents(currentToolbar);
			if (registeredComponents != null)
			{
				rebuildToolbar(currentToolbar, registeredComponents);
			}
		}

		restoreRemovedComponents();
		detachLeadingComponent();
		currentToolbar = null;
		currentToolbarUsesRegistry = false;
	}

	private void hideComponent(Component component)
	{
		Container parent = component.getParent();
		if (parent == null)
		{
			return;
		}

		removedComponents.putIfAbsent(component, new RemovedComponent(
			component,
			parent,
			parent.getComponentZOrder(component),
			component.isVisible()));
		parent.remove(component);
	}

	private void restoreComponent(Component component)
	{
		RemovedComponent removed = removedComponents.remove(component);
		if (removed != null)
		{
			restoreComponent(removed);
		}
	}

	private void restoreRemovedComponents()
	{
		List<RemovedComponent> removed = new ArrayList<>(
			removedComponents.values());
		removed.sort(Comparator.comparingInt(RemovedComponent::getIndex));
		removedComponents.clear();

		Set<Container> parents = Collections.newSetFromMap(
			new IdentityHashMap<>());
		for (RemovedComponent component : removed)
		{
			restoreComponent(component);
			parents.add(component.getParent());
		}

		for (Container parent : parents)
		{
			revalidateToolbar(parent);
		}
	}

	private static void restoreComponent(RemovedComponent removed)
	{
		Component component = removed.getComponent();
		Container parent = removed.getParent();
		if (component.getParent() == null)
		{
			int index = Math.min(removed.getIndex(), parent.getComponentCount());
			parent.add(component, index);
		}
		component.setVisible(removed.isVisible());
	}

	private static List<Component> filterAllowedComponents(
		List<Component> components)
	{
		List<Component> allowed = new ArrayList<>();
		for (Component component : components)
		{
			if (containsAllowedLabel(component))
			{
				allowed.add(component);
			}
		}
		return allowed;
	}

	private void addLeadingComponent(List<Component> components)
	{
		if (leadingComponent != null)
		{
			components.add(0, leadingComponent);
		}
	}

	private void attachLeadingComponent(Container toolbar)
	{
		if (leadingComponent == null || leadingComponent.getParent() == toolbar)
		{
			return;
		}

		if (leadingComponent.getParent() != null)
		{
			leadingComponent.getParent().remove(leadingComponent);
		}
		toolbar.add(leadingComponent, 0);
	}

	private void detachLeadingComponent()
	{
		if (leadingComponent != null && leadingComponent.getParent() != null)
		{
			Container parent = leadingComponent.getParent();
			parent.remove(leadingComponent);
			revalidateToolbar(parent);
		}
	}

	private boolean isLeadingComponent(Component component)
	{
		return leadingComponent != null
			&& (component == leadingComponent
				|| SwingUtilities.isDescendingFrom(component, leadingComponent));
	}

	private static void rebuildToolbar(
		Container toolbar,
		List<Component> components)
	{
		Component[] currentComponents = toolbar.getComponents();
		if (currentComponents.length == components.size())
		{
			boolean unchanged = true;
			for (int i = 0; i < currentComponents.length; i++)
			{
				if (currentComponents[i] != components.get(i))
				{
					unchanged = false;
					break;
				}
			}
			if (unchanged)
			{
				return;
			}
		}

		toolbar.removeAll();
		for (Component component : components)
		{
			toolbar.add(component);
		}
		revalidateToolbar(toolbar);
	}

	private static void revalidateToolbar(Container toolbar)
	{
		toolbar.setMaximumSize(toolbar.getPreferredSize());
		toolbar.revalidate();
		toolbar.repaint();
		if (toolbar.getParent() != null)
		{
			toolbar.getParent().revalidate();
			toolbar.getParent().repaint();
		}
	}

	private static List<Component> getRegisteredComponents(Container toolbar)
	{
		Field entriesField = findField(toolbar.getClass(), "entries");
		if (entriesField == null)
		{
			return null;
		}

		try
		{
			entriesField.setAccessible(true);
			Object entriesObject = entriesField.get(toolbar);
			if (!(entriesObject instanceof Map))
			{
				return null;
			}

			List<Component> components = new ArrayList<>();
			for (Object value : ((Map<?, ?>) entriesObject).values())
			{
				if (!(value instanceof Component))
				{
					return null;
				}
				components.add((Component) value);
			}
			return components;
		}
		catch (IllegalAccessException | RuntimeException ignored)
		{
			return null;
		}
	}

	private static Field findField(Class<?> type, String name)
	{
		for (Class<?> current = type; current != null; current = current.getSuperclass())
		{
			try
			{
				return current.getDeclaredField(name);
			}
			catch (NoSuchFieldException ignored)
			{
				// Continue with the superclass.
			}
		}
		return null;
	}

	private static Component findAction(List<Component> components, boolean input)
	{
		for (Component component : components)
		{
			if (hasMatchingLabel(component, input))
			{
				return findActionComponent(component);
			}
		}
		return null;
	}

	private static Component findActionComponent(Component component)
	{
		Component fallback = null;
		for (Component current = component; current != null; current = current.getParent())
		{
			if (current instanceof AbstractButton)
			{
				return current;
			}

			if (fallback == null && isClickableComponent(current))
			{
				fallback = current;
			}
		}
		return fallback;
	}

	private static Container findCommonAncestor(Component first, Component second)
	{
		Set<Component> ancestors = Collections.newSetFromMap(
			new IdentityHashMap<>());
		for (Component current = first; current != null; current = current.getParent())
		{
			ancestors.add(current);
		}

		for (Component current = second; current != null; current = current.getParent())
		{
			if (current instanceof Container && ancestors.contains(current))
			{
				return (Container) current;
			}
		}
		return null;
	}

	private static boolean isSafeToolbar(Component root, Container toolbar)
	{
		if (toolbar == null || toolbar == root || toolbar instanceof Window)
		{
			return false;
		}

		int actionCount = collectActionComponents(toolbar).size();
		if (actionCount < 2 || actionCount > MAX_TOOLBAR_ACTIONS)
		{
			return false;
		}

		int rootHeight = root.getHeight();
		int toolbarHeight = toolbar.getHeight();
		int relativeHeightLimit = Math.max(MAX_TOOLBAR_HEIGHT, rootHeight / 3);
		return rootHeight <= 0 || toolbarHeight <= 0 || toolbarHeight <= relativeHeightLimit;
	}

	private static Set<Component> collectActionComponents(Component root)
	{
		Set<Component> actions = new LinkedHashSet<>();
		for (Component component : collectComponents(root))
		{
			if (isClickableComponent(component) && !hasClickableDescendant(component))
			{
				actions.add(component);
			}
		}
		return actions;
	}

	private static boolean hasClickableDescendant(Component component)
	{
		if (!(component instanceof Container))
		{
			return false;
		}

		for (Component child : ((Container) component).getComponents())
		{
			if (isClickableComponent(child) || hasClickableDescendant(child))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isClickableComponent(Component component)
	{
		if (component instanceof AbstractButton)
		{
			return true;
		}

		if (!(component instanceof JComponent))
		{
			return false;
		}

		JComponent swingComponent = (JComponent) component;
		return swingComponent.getToolTipText() != null
			&& component.getMouseListeners().length > 0;
	}

	private static boolean containsAllowedLabel(Component component)
	{
		if (hasMatchingLabel(component, true)
			|| hasMatchingLabel(component, false)
			|| hasSidebarLabel(component))
		{
			return true;
		}

		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				if (containsAllowedLabel(child))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static boolean hasMatchingLabel(Component component, boolean input)
	{
		for (String label : getLabels(component))
		{
			if (input ? isInputLabel(label) : isLogsLabel(label))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isInputLabel(String label)
	{
		return "enable input".equals(label) || "disable input".equals(label);
	}

	private static boolean isLogsLabel(String label)
	{
		return "show console".equals(label)
			|| "hide console".equals(label)
			|| "show logs".equals(label)
			|| "hide logs".equals(label);
	}

	private static boolean hasSidebarLabel(Component component)
	{
		for (String label : getLabels(component))
		{
			if ("open sidebar".equals(label) || "close sidebar".equals(label))
			{
				return true;
			}
		}
		return false;
	}

	private static List<String> getLabels(Component component)
	{
		List<String> labels = new ArrayList<>();
		if (component instanceof JComponent)
		{
			addLabel(labels, ((JComponent) component).getToolTipText());
		}
		if (component instanceof AbstractButton)
		{
			addLabel(labels, ((AbstractButton) component).getText());
		}

		AccessibleContext accessibleContext = component.getAccessibleContext();
		if (accessibleContext != null)
		{
			addLabel(labels, accessibleContext.getAccessibleName());
			addLabel(labels, accessibleContext.getAccessibleDescription());
		}
		return labels;
	}

	private static void addLabel(List<String> labels, String value)
	{
		if (value == null)
		{
			return;
		}

		String withoutHtml = HTML_TAG.matcher(value).replaceAll(" ");
		String normalized = WHITESPACE.matcher(withoutHtml)
			.replaceAll(" ")
			.trim()
			.toLowerCase(Locale.ENGLISH);
		if (!normalized.isEmpty())
		{
			labels.add(normalized);
		}
	}

	private static List<Component> collectComponents(Component root)
	{
		List<Component> components = new ArrayList<>();
		collectComponents(root, components);
		return components;
	}

	private static void collectComponents(Component component, List<Component> components)
	{
		components.add(component);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				collectComponents(child, components);
			}
		}
	}

	private static void requireEventDispatchThread()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException("Toolbar visibility must be updated on the EDT");
		}
	}

	private static final class RemovedComponent
	{
		private final Component component;
		private final Container parent;
		private final int index;
		private final boolean visible;

		private RemovedComponent(
			Component component,
			Container parent,
			int index,
			boolean visible)
		{
			this.component = component;
			this.parent = parent;
			this.index = index;
			this.visible = visible;
		}

		private Component getComponent()
		{
			return component;
		}

		private Container getParent()
		{
			return parent;
		}

		private int getIndex()
		{
			return index;
		}

		private boolean isVisible()
		{
			return visible;
		}
	}
}
