/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.awt.Component;
import java.util.IdentityHashMap;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ExternalScriptListVisibilityControllerTest
{
	@Test
	public void hidesExistingAndNewExternalRowsAndRestoresThem()
		throws Exception
	{
		JPanel[] rootRef = new JPanel[1];
		JPanel[] externalRef = new JPanel[1];
		JPanel[] internalRef = new JPanel[1];
		JPanel[] addedRef = new JPanel[1];
		ExternalScriptListVisibilityController[] controllerRef =
			new ExternalScriptListVisibilityController[1];
		SwingUtilities.invokeAndWait(() ->
		{
			JPanel root = new JPanel();
			JPanel externalRow = new JPanel();
			JPanel internalRow = new JPanel();
			Map<Component, Plugin> plugins = new IdentityHashMap<>();
			plugins.put(externalRow, new ExternalPlugin());
			plugins.put(internalRow, new InternalPlugin());
			root.add(externalRow);
			root.add(internalRow);

			ExternalScriptListVisibilityController controller =
				new ExternalScriptListVisibilityController(plugins::get);
			controller.start(root);
			rootRef[0] = root;
			externalRef[0] = externalRow;
			internalRef[0] = internalRow;
			controllerRef[0] = controller;
		});

		SwingUtilities.invokeAndWait(() ->
		{
			assertNull(externalRef[0].getParent());
			assertSame(rootRef[0], internalRef[0].getParent());

			JPanel addedLater = new JPanel();
			addedRef[0] = addedLater;
			Map<Component, Plugin> plugins = new IdentityHashMap<>();
			plugins.put(addedLater, new ExternalPlugin());
			ExternalScriptListVisibilityController replacement =
				new ExternalScriptListVisibilityController(component ->
					component == addedLater ? plugins.get(component) : null);
			controllerRef[0].stop();
			replacement.start(rootRef[0]);
			controllerRef[0] = replacement;
			rootRef[0].add(addedLater);
		});

		SwingUtilities.invokeAndWait(() ->
		{
			assertNull(addedRef[0].getParent());
			controllerRef[0].stop();
			JPanel afterStop = new JPanel();
			rootRef[0].add(afterStop);
			assertSame(rootRef[0], afterStop.getParent());
		});
	}

	@Test
	public void hidesOnlyPluginsMarkedExternal()
	{
		assertTrue(ExternalScriptListVisibilityController.shouldHide(
			new ExternalPlugin()));
		assertTrue(!ExternalScriptListVisibilityController.shouldHide(
			new InternalPlugin()));
		assertTrue(!ExternalScriptListVisibilityController.shouldHide(null));
	}

	@PluginDescriptor(name = "External", isExternal = true)
	private static final class ExternalPlugin extends Plugin
	{
	}

	@PluginDescriptor(name = "Internal")
	private static final class InternalPlugin extends Plugin
	{
	}
}
