/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.util.TreeMap;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.NavigationButton;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ToolbarVisibilityControllerTest
{
	@Test
	public void hidesOnlyNonessentialButtonsAndRestoresThem() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			JPanel toolbar = new JPanel();
			JButton settings = button("Settings");
			JButton input = button("Enable Input");
			JButton logs = button("Show console");
			JButton sidebar = button("Close sidebar");
			JButton outside = button("Outside");
			toolbar.add(settings);
			toolbar.add(input);
			toolbar.add(logs);
			toolbar.add(sidebar);
			root.add(toolbar);
			root.add(outside);

			ToolbarVisibilityController controller =
				new ToolbarVisibilityController();
			controller.apply(root);

			assertNull(settings.getParent());
			assertSame(toolbar, input.getParent());
			assertSame(toolbar, logs.getParent());
			assertSame(toolbar, sidebar.getParent());
			assertEquals(3, toolbar.getComponentCount());
			assertTrue(outside.isVisible());

			input.setToolTipText("Disable Input");
			logs.setToolTipText("Hide console");
			controller.apply(root);
			assertSame(toolbar, input.getParent());
			assertSame(toolbar, logs.getParent());

			controller.restore();
			assertSame(toolbar, settings.getParent());
			assertEquals(4, toolbar.getComponentCount());
		});
	}

	@Test
	public void addsLeadingGroupOnTheLeftAndRemovesItOnRestore()
		throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			RegisteredToolbar toolbar = new RegisteredToolbar();
			JPanel controls = new JPanel();
			JButton input = button("Enable Input");
			JButton logs = button("Show console");
			JButton sidebar = button("Open sidebar");
			JButton extra = button("Settings");
			toolbar.register("input", input);
			toolbar.register("logs", logs);
			toolbar.register("sidebar", sidebar);
			toolbar.register("extra", extra);
			root.add(toolbar);

			ToolbarVisibilityController controller =
				new ToolbarVisibilityController(controls);
			controller.apply(root);

			assertSame(controls, toolbar.getComponent(0));
			assertEquals(4, toolbar.getComponentCount());
			assertNull(extra.getParent());

			controller.restore();
			assertNull(controls.getParent());
			assertSame(toolbar, extra.getParent());
			assertEquals(4, toolbar.getComponentCount());
		});
	}

	@Test
	public void handlesToolbarRebuilds() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			RegisteredToolbar toolbar = new RegisteredToolbar();
			root.add(toolbar);
			JButton input = button("Enable Input");
			JButton logs = button("Show console");
			JButton firstExtra = button("First Extra");
			toolbar.register("input", input);
			toolbar.register("logs", logs);
			toolbar.register("firstExtra", firstExtra);

			ToolbarVisibilityController controller =
				new ToolbarVisibilityController();
			controller.apply(root);
			assertNull(firstExtra.getParent());

			toolbar.unregister("input");
			toolbar.unregister("firstExtra");
			toolbar.register("inputReplacement", button("Disable Input"));
			logs.setToolTipText("Hide console");
			JButton rebuiltExtra = button("Rebuilt Extra");
			toolbar.register("rebuiltExtra", rebuiltExtra);
			controller.apply(root);

			assertNull(rebuiltExtra.getParent());
			controller.restore();
			assertNull(firstExtra.getParent());
			assertSame(toolbar, rebuiltExtra.getParent());
		});
	}

	@Test
	public void leavesUnrelatedContainersUntouched() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			JButton input = button("Enable Input");
			JButton unrelated = button("Settings");
			root.add(input);
			root.add(unrelated);

			new ToolbarVisibilityController().apply(root);
			assertTrue(input.isVisible());
			assertTrue(unrelated.isVisible());
		});
	}

	@Test
	public void stableToolbarDoesNotRescanTheWindow() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			CountingPanel root = new CountingPanel();
			JPanel toolbar = new JPanel();
			toolbar.add(button("Enable Input"));
			toolbar.add(button("Show console"));
			toolbar.add(button("Settings"));
			root.add(toolbar);
			ToolbarVisibilityController controller = new ToolbarVisibilityController();
			controller.apply(root);
			int reads = root.childReads;
			for (int i = 0; i < 20; i++)
			{
				controller.apply(root);
				controller.retryDiscovery(root);
			}
			assertEquals(reads, root.childReads);
			controller.restore();
		});
	}

	@Test
	public void reactsToRegistryAdditionsAndDetachedButtonLabelChanges() throws Exception
	{
		ToolbarVisibilityController[] controller = new ToolbarVisibilityController[1];
		RegisteredToolbar toolbar = new RegisteredToolbar();
		JButton extra = button("Settings");
		JButton added = button("New settings");
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			toolbar.register("input", button("Enable Input"));
			toolbar.register("logs", button("Show console"));
			toolbar.register("extra", extra);
			root.add(toolbar);
			controller[0] = new ToolbarVisibilityController();
			controller[0].apply(root);
			extra.setToolTipText("Show logs");
			toolbar.register("added", added);
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertSame(toolbar, extra.getParent());
			assertNull(added.getParent());
			extra.setToolTipText("Settings");
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertNull(extra.getParent());
			controller[0].restore();
			assertSame(toolbar, extra.getParent());
			assertSame(toolbar, added.getParent());
		});
	}

	@Test
	public void discoversReplacementToolbarAndCancelsQueuedWorkOnRestore() throws Exception
	{
		JPanel root = new JPanel();
		RegisteredToolbar first = new RegisteredToolbar();
		RegisteredToolbar second = new RegisteredToolbar();
		JButton firstExtra = button("First settings");
		JButton secondExtra = button("Second settings");
		ToolbarVisibilityController controller = new ToolbarVisibilityController();
		int baselineListeners = firstExtra.getPropertyChangeListeners().length;
		SwingUtilities.invokeAndWait(() ->
		{
			first.register("input", button("Enable Input"));
			first.register("logs", button("Show console"));
			first.register("extra", firstExtra);
			second.register("input", button("Disable Input"));
			second.register("logs", button("Hide console"));
			second.register("extra", secondExtra);
			root.add(first);
			controller.apply(root);
			root.remove(first);
			root.add(second);
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertSame(first, firstExtra.getParent());
			assertEquals(baselineListeners, firstExtra.getPropertyChangeListeners().length);
			assertNull(secondExtra.getParent());
			secondExtra.setToolTipText("Show logs");
			controller.restore();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertSame(second, secondExtra.getParent());
			secondExtra.setToolTipText("Settings");
			assertSame(second, secondExtra.getParent());
		});
	}

	@Test
	public void realHostToolbarKeepsIndexedAddsSafeAndRestoresAllRegistryChanges() throws Exception
	{
		HostToolbar[] host = new HostToolbar[1];
		ToolbarVisibilityController[] controller = new ToolbarVisibilityController[1];
		NavigationButton[] removed = new NavigationButton[1];
		NavigationButton[] added = new NavigationButton[1];
		Object[] originalRegistry = new Object[1];
		JPanel leading = new JPanel();
		SwingUtilities.invokeAndWait(() ->
		{
			host[0] = new HostToolbar();
			host[0].add("Enable Input", 0);
			host[0].add("Show console", 1);
			removed[0] = host[0].add("Settings", 2);
			for (int i = 3; i < 12; i++)
			{
				host[0].add("Hidden " + i, i);
			}
			originalRegistry[0] = host[0].entries();
			JPanel root = new JPanel();
			root.add(host[0].panel);
			controller[0] = new ToolbarVisibilityController(leading);
			controller[0].apply(root);
			assertEquals(3, host[0].panel.getComponentCount());
			added[0] = host[0].add("Late hidden button", 100);
			host[0].remove(removed[0]);
			assertNull(host[0].add(added[0])); // The original duplicate result is retained.
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals(3, host[0].panel.getComponentCount());
			assertSame(leading, host[0].panel.getComponent(0));
			assertNull(host[0].entries().get(added[0]).getParent());
			assertFalse(host[0].entries().containsKey(removed[0]));
			host[0].add("Show logs", 200);
			controller[0].restore();
			assertSame(originalRegistry[0], host[0].entries());
			assertTrue(host[0].entries().containsKey(added[0]));
			assertFalse(host[0].entries().containsKey(removed[0]));
			assertNull(leading.getParent());
			assertEquals(host[0].entries().size(), host[0].panel.getComponentCount());
		});
		SwingUtilities.invokeAndWait(() ->
		{
			// No old filter callback may compact the restored toolbar again.
			assertEquals(host[0].entries().size(), host[0].panel.getComponentCount());
			host[0].add("After stop", 300);
			assertEquals(host[0].entries().size(), host[0].panel.getComponentCount());
		});
	}

	@Test
	public void pluginIsEnabledByDefaultAndHasPublicNoArgConstructor()
		throws Exception
	{
		PluginDescriptor descriptor = MinimalMicrobotToolbarPlugin.class
			.getAnnotation(PluginDescriptor.class);
		assertNotNull(descriptor);
		assertTrue(descriptor.enabledByDefault());

		Constructor<MinimalMicrobotToolbarPlugin> constructor =
			MinimalMicrobotToolbarPlugin.class.getConstructor();
		assertNotNull(constructor.newInstance());
	}

	private static JButton button(String tooltip)
	{
		JButton button = new JButton();
		button.setToolTipText(tooltip);
		return button;
	}

	private static final class RegisteredToolbar extends JPanel
	{
		private final Map<String, Component> entries = new LinkedHashMap<>();

		private void register(String key, Component component)
		{
			entries.put(key, component);
			add(component);
		}

		private void unregister(String key)
		{
			Component component = entries.remove(key);
			if (component != null && component.getParent() == this)
			{
				remove(component);
			}
		}
	}

	private static final class CountingPanel extends JPanel
	{
		private int childReads;

		@Override
		public Component[] getComponents()
		{
			childReads++;
			return super.getComponents();
		}
	}

	/** Uses the host's real private registry and add/remove implementation. */
	private static final class HostToolbar
	{
		private final Container panel;
		private final Method add;
		private final Method remove;
		private final Field entries;

		private HostToolbar()
		{
			try
			{
				Class<?> type = Class.forName("net.runelite.client.ui.ClientToolbarPanel");
				Constructor<?> constructor = type.getDeclaredConstructor();
				constructor.setAccessible(true);
				panel = (Container) constructor.newInstance();
				add = type.getDeclaredMethod("add", NavigationButton.class, boolean.class);
				remove = type.getDeclaredMethod("remove", NavigationButton.class);
				entries = type.getDeclaredField("entries");
				add.setAccessible(true);
				remove.setAccessible(true);
				entries.setAccessible(true);
			}
			catch (ReflectiveOperationException ex)
			{
				throw new AssertionError(ex);
			}
		}

		private NavigationButton add(String tooltip, int priority)
		{
			NavigationButton button = NavigationButton.builder()
				.icon(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB))
				.tooltip(tooltip).priority(priority).build();
			add(button);
			return button;
		}

		private Object add(NavigationButton button)
		{
			return invoke(add, button, false);
		}

		private void remove(NavigationButton button)
		{
			invoke(remove, button);
		}

		private Object invoke(Method method, Object... arguments)
		{
			try
			{
				return method.invoke(panel, arguments);
			}
			catch (InvocationTargetException ex)
			{
				throw new AssertionError(ex.getCause());
			}
			catch (ReflectiveOperationException ex)
			{
				throw new AssertionError(ex);
			}
		}

		@SuppressWarnings("unchecked")
		private TreeMap<NavigationButton, Component> entries()
		{
			try
			{
				return (TreeMap<NavigationButton, Component>) entries.get(panel);
			}
			catch (IllegalAccessException ex)
			{
				throw new AssertionError(ex);
			}
		}
	}
}
