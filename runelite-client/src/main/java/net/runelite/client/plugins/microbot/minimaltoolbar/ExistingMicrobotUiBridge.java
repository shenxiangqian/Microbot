/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;

final class ExistingMicrobotUiBridge
{
	private final Method openConfigurationPanelMethod;

	ExistingMicrobotUiBridge()
	{
		openConfigurationPanelMethod = resolveOpenConfigurationPanelMethod();
	}

	void openConfigurationPanel(
		MicrobotPluginListPanel pluginListPanel,
		Plugin plugin,
		ClientToolbar clientToolbar)
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException(
				"Microbot configuration must open on the EDT");
		}

		NavigationButton navigation =
			clientToolbar.findSidebarNavigation("Community Plugins");
		if (navigation == null)
		{
			throw new IllegalStateException(
				"Community Plugins navigation is unavailable");
		}

		clientToolbar.openPanel(navigation);
		// The loader publishes its change event asynchronously. Refresh before looking
		// up the newly created plugin by identity in the existing configuration UI.
		pluginListPanel.rebuildPluginList();
		try
		{
			openConfigurationPanelMethod.invoke(pluginListPanel, plugin);
		}
		catch (IllegalAccessException ex)
		{
			throw new IllegalStateException(
				"Cannot access the existing plugin configuration panel", ex);
		}
		catch (InvocationTargetException ex)
		{
			Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw new IllegalStateException(
				"Existing plugin configuration panel failed to open", cause);
		}
	}

	static Method resolveOpenConfigurationPanelMethod()
	{
		try
		{
			Method method = MicrobotPluginListPanel.class.getDeclaredMethod(
				"openConfigurationPanel",
				Plugin.class);
			method.setAccessible(true);
			return method;
		}
		catch (NoSuchMethodException | RuntimeException ex)
		{
			throw new IllegalStateException(
				"Existing Microbot configuration entry point is unavailable", ex);
		}
	}
}
