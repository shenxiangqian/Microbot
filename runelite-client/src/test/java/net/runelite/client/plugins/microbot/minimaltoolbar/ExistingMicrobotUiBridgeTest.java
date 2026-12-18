/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import javax.swing.SwingUtilities;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExistingMicrobotUiBridgeTest
{
	@Test
	public void resolvesExistingConfigurationEntryPoint()
	{
		Method method =
			ExistingMicrobotUiBridge.resolveOpenConfigurationPanelMethod();
		assertEquals("openConfigurationPanel", method.getName());
		assertEquals(Plugin.class, method.getParameterTypes()[0]);
	}

	@Test
	public void refreshesPluginInstancesBeforeOpeningConfiguration() throws Exception
	{
		MicrobotPluginListPanel panel = mock(MicrobotPluginListPanel.class);
		ClientToolbar toolbar = mock(ClientToolbar.class);
		NavigationButton navigation = mock(NavigationButton.class);
		Plugin plugin = mock(Plugin.class);
		when(toolbar.findSidebarNavigation("Community Plugins")).thenReturn(navigation);

		SwingUtilities.invokeAndWait(() ->
			new ExistingMicrobotUiBridge().openConfigurationPanel(panel, plugin, toolbar));

		verify(toolbar).openPanel(navigation);
		List<String> calls = mockingDetails(panel).getInvocations().stream()
			.map(invocation -> invocation.getMethod().getName())
			.collect(Collectors.toList());
		assertEquals(Arrays.asList("rebuildPluginList", "openConfigurationPanel"), calls);
		assertSame(plugin, mockingDetails(panel).getInvocations().stream()
			.filter(invocation -> invocation.getMethod().getName().equals("openConfigurationPanel"))
			.findFirst().get().getArgument(0));
	}
}
