/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.awt.Component;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.PluginDescriptor;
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
}
