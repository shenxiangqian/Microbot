/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Method;
import net.runelite.client.plugins.Plugin;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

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
}
