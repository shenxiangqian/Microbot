/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExternalScriptListEntryTest
{
	@Test
	public void exposesAndSearchesExternalMetadata()
	{
		Plugin plugin = new SampleExternalPlugin();
		PluginDescriptor descriptor =
			plugin.getClass().getAnnotation(PluginDescriptor.class);
		ExternalScriptListEntry entry = new ExternalScriptListEntry(
			plugin,
			descriptor,
			"2.4.1",
			true,
			false);

		assertTrue(entry.matches("sample"));
		assertTrue(entry.matches("tester combat"));
		assertTrue(entry.matches("2.4.1"));
		assertTrue(entry.matches("SampleExternalPlugin"));
		assertTrue(entry.hasConfiguration());
		assertFalse(entry.isActive());
	}

	@PluginDescriptor(
		name = "<html><b>Sample Script</b></html>",
		description = "A searchable external script",
		tags = {"combat", "test"},
		authors = {"Tester"},
		version = "1.0.0",
		isExternal = true
	)
	public static class SampleExternalPlugin extends Plugin
	{
	}
}
