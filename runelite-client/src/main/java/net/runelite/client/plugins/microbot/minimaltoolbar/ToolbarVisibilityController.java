/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.event.ContainerEvent;
import java.awt.event.ContainerListener;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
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
import java.util.TreeMap;
import java.util.regex.Pattern;
import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;

@Slf4j
final class ToolbarVisibilityController
{
	private static final int MAX_TOOLBAR_ACTIONS = 100;
	private static final int MAX_TOOLBAR_HEIGHT = 160;
	private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private final Map<Component, RemovedComponent> removedComponents =
		new IdentityHashMap<>();

	private final Component leadingComponent;
	private final Runnable discoveryChanged;
	private final Set<Component> observedComponents = new LinkedHashSet<>();
	private final ContainerListener containerListener = new ContainerListener()
	{
		@Override
		public void componentAdded(ContainerEvent event)
		{
			if (!updating)
			{
				observe(event.getChild());
				requestRefresh();
			}
		}

		@Override
		public void componentRemoved(ContainerEvent event)
		{
			if (!updating)
			{
				forget(event.getChild());
				requestRefresh();
			}
		}
	};
	private final PropertyChangeListener labelListener = this::onLabelChanged;
	private Component root;
	private Container currentToolbar;
	private boolean currentToolbarUsesRegistry;
	private List<Component> registeredSnapshot = Collections.emptyList();
	private Class<?> registryType;
	private Field registryField;
	private TreeMap<?, ?> originalRegistry;
	private ObservedToolbarEntries observedRegistry;
	private boolean registryWarningLogged;
	private boolean updating;
	private boolean dirty;
	private boolean refreshQueued;
	private long generation;

	ToolbarVisibilityController()
	{
		this(null);
	}

	ToolbarVisibilityController(Component leadingComponent)
	{
		this(leadingComponent, () -> { });
	}

	ToolbarVisibilityController(Component leadingComponent, Runnable discoveryChanged)
	{
		this.leadingComponent = leadingComponent;
		this.discoveryChanged = discoveryChanged;
	}

	void apply(Component root)
	{
		requireEventDispatchThread();
		if (this.root != root)
		{
			restore();
			this.root = root;
			observe(root);
			dirty = true;
		}
		refresh();
	}

	boolean isDiscovered()
	{
		return currentToolbar != null && isWithinRoot(currentToolbar);
	}

	void retryDiscovery(Component root)
	{
		requireEventDispatchThread();
		if (!isDiscovered())
		{
			dirty = true;
			apply(root);
		}
	}

	private void refresh()
	{
		if (!dirty || root == null || updating)
		{
			return;
		}
		dirty = false;
		boolean previouslyDiscovered = currentToolbar != null;
		updating = true;
		try
		{
			if (!isDiscovered())
			{
				restoreToolbar();
				List<Component> components = new ArrayList<>();
				for (Component component : observedComponents)
				{
					if (isWithinRoot(component))
					{
						components.add(component);
					}
				}
				Component input = findAction(components, true);
				Component logs = findAction(components, false);
				Container toolbar = input == null || logs == null
					? null : findCommonAncestor(input, logs);
				if (!isSafeToolbar(root, toolbar))
				{
					return;
				}
				currentToolbar = toolbar;
			}
			applyToToolbar(currentToolbar);
		}
		finally
		{
			updating = false;
			if (previouslyDiscovered != isDiscovered())
			{
				discoveryChanged.run();
			}
		}
	}

	private void applyToToolbar(Container toolbar)
	{
		List<Component> registeredComponents = getRegisteredComponents(toolbar);
		if (registryField != null && (registeredComponents == null || !observeRegistry(toolbar)))
		{
			// ClientToolbarPanel computes insertion indices from its complete registry.
			// Without the adapter, removing children could break its next indexed add.
			return;
		}
		if (registeredComponents != null)
		{
			currentToolbarUsesRegistry = true;
			for (Component old : registeredSnapshot)
			{
				if (!registeredComponents.contains(old) && !isWithinRoot(old))
				{
					forget(old);
				}
			}
			registeredSnapshot = registeredComponents;
			for (Component component : registeredComponents)
			{
				observe(component);
			}
			List<Component> allowedComponents =
				filterAllowedComponents(registeredComponents);
			addLeadingComponent(allowedComponents);
			rebuildToolbar(toolbar, allowedComponents);
			return;
		}

		currentToolbarUsesRegistry = false;
		attachLeadingComponent(toolbar);
		Set<Component> actionComponents = collectActionComponents(toolbar);
		actionComponents.addAll(removedComponents.keySet());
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
		generation++;
		refreshQueued = false;
		dirty = false;
		root = null;
		for (Component component : observedComponents)
		{
			component.removePropertyChangeListener(labelListener);
			if (component instanceof Container)
			{
				((Container) component).removeContainerListener(containerListener);
			}
		}
		observedComponents.clear();
		restoreToolbar();
	}

	private void restoreToolbar()
	{
		if (currentToolbar != null && !isWithinRoot(currentToolbar))
		{
			for (Component component : registeredSnapshot)
			{
				forget(component);
			}
			for (Component component : removedComponents.keySet())
			{
				forget(component);
			}
		}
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
		restoreRegistry();
		currentToolbar = null;
		currentToolbarUsesRegistry = false;
		registeredSnapshot = Collections.emptyList();
		registryType = null;
		registryField = null;
	}

	private boolean observeRegistry(Container toolbar)
	{
		try
		{
			registryField.setAccessible(true);
			Object entries = registryField.get(toolbar);
			if (!(entries instanceof TreeMap) || entries == observedRegistry)
			{
				return true;
			}
			TreeMap<?, ?> original = (TreeMap<?, ?>) entries;
			ObservedToolbarEntries replacement = new ObservedToolbarEntries(original,
				this::beforeRegistryMutation, this::requestRefresh);
			registryField.set(toolbar, replacement);
			originalRegistry = original;
			observedRegistry = replacement;
			return true;
		}
		catch (IllegalAccessException | RuntimeException ex)
		{
			if (!registryWarningLogged)
			{
				registryWarningLogged = true;
				log.warn("Could not observe the toolbar registry; keeping its original buttons", ex);
			}
			return false;
		}
	}

	private void beforeRegistryMutation()
	{
		if (updating || currentToolbar == null || observedRegistry == null)
		{
			return;
		}
		updating = true;
		try
		{
			// The original putIfAbsent/remove and subsequent indexed component add
			// execute synchronously on the EDT, before our queued filter can run.
			rebuildToolbar(currentToolbar, new ArrayList<>(observedRegistry.values()));
		}
		finally
		{
			updating = false;
		}
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	private void restoreRegistry()
	{
		if (observedRegistry == null)
		{
			return;
		}
		observedRegistry.detach();
		try
		{
			if (registryField.get(currentToolbar) == observedRegistry)
			{
				// Keep additions and removals made while the filter was installed.
				TreeMap original = originalRegistry;
				original.clear();
				original.putAll(observedRegistry);
				registryField.set(currentToolbar, original);
			}
		}
		catch (IllegalAccessException | RuntimeException ex)
		{
			// The detached map still behaves as an ordinary TreeMap, and the full
			// component list has already been restored above.
			log.warn("Could not restore the toolbar registry; leaving its complete entries installed", ex);
		}
		originalRegistry = null;
		observedRegistry = null;
	}

	private boolean isWithinRoot(Component component)
	{
		return root != null && (component == root || SwingUtilities.isDescendingFrom(component, root));
	}

	private void observe(Component component)
	{
		if (component == null || !observedComponents.add(component))
		{
			return;
		}
		component.addPropertyChangeListener(labelListener);
		if (component instanceof Container)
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
		if (observedComponents.remove(component))
		{
			component.removePropertyChangeListener(labelListener);
			if (component instanceof Container)
			{
				Container container = (Container) component;
				container.removeContainerListener(containerListener);
				for (Component child : container.getComponents())
				{
					forget(child);
				}
			}
		}
	}

	private void onLabelChanged(PropertyChangeEvent event)
	{
		String property = event.getPropertyName();
		if (!updating && ("ToolTipText".equals(property) || "text".equals(property)
			|| "name".equals(property) || AccessibleContext.ACCESSIBLE_NAME_PROPERTY.equals(property)
			|| AccessibleContext.ACCESSIBLE_DESCRIPTION_PROPERTY.equals(property)))
		{
			Component component = (Component) event.getSource();
			if (currentToolbar == null || SwingUtilities.isDescendingFrom(component, currentToolbar)
				|| removedComponents.containsKey(component) || containsAllowedLabel(component))
			{
				requestRefresh();
			}
		}
	}

	private void requestRefresh()
	{
		if (root == null)
		{
			return;
		}
		dirty = true;
		if (refreshQueued)
		{
			return;
		}
		refreshQueued = true;
		long requestedGeneration = generation;
		SwingUtilities.invokeLater(() ->
		{
			if (requestedGeneration != generation)
			{
				return;
			}
			refreshQueued = false;
			refresh();
		});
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

	private List<Component> getRegisteredComponents(Container toolbar)
	{
		if (registryType != toolbar.getClass())
		{
			registryType = toolbar.getClass();
			registryField = findField(registryType, "entries");
		}
		Field entriesField = registryField;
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

	/** Preserves TreeMap semantics while preparing the host's indexed UI mutations. */
	private static final class ObservedToolbarEntries extends TreeMap<Object, Component>
	{
		private Runnable beforeChange;
		private Runnable afterChange;

		@SuppressWarnings({"rawtypes", "unchecked"})
		private ObservedToolbarEntries(TreeMap<?, ?> original, Runnable beforeChange, Runnable afterChange)
		{
			super((Comparator) original.comparator());
			super.putAll((Map) original);
			this.beforeChange = beforeChange;
			this.afterChange = afterChange;
		}

		@Override
		public Component putIfAbsent(Object key, Component value)
		{
			beforeChange.run();
			try
			{
				return super.putIfAbsent(key, value);
			}
			finally
			{
				afterChange.run();
			}
		}

		@Override
		public Component remove(Object key)
		{
			beforeChange.run();
			try
			{
				return super.remove(key);
			}
			finally
			{
				afterChange.run();
			}
		}

		private void detach()
		{
			beforeChange = () -> { };
			afterChange = () -> { };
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
