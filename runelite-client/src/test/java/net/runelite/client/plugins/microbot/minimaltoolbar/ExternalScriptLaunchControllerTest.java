/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertSame;

public class ExternalScriptLaunchControllerTest
{
	@Test
	public void restartsLastPluginAfterCurrentPluginStops()
	{
		Plugin lastPlugin = new TestPlugin();
		assertSame(
			lastPlugin,
			ExternalScriptLaunchController.selectRestartTarget(
				null,
				lastPlugin));
	}

	@Test
	public void activePluginTakesPriorityForRestart()
	{
		Plugin currentPlugin = new TestPlugin();
		Plugin lastPlugin = new TestPlugin();
		assertSame(
			currentPlugin,
			ExternalScriptLaunchController.selectRestartTarget(
				currentPlugin,
				lastPlugin));
	}

	@Test
	public void matchesExternalScriptByExactDisplayOrInternalName()
	{
		Plugin plugin = new TestPlugin();
		List<Plugin> installed = Collections.singletonList(plugin);

		assertEquals(
			Collections.singletonList(plugin),
			ExternalScriptLaunchController.findRequestedScripts(
				"Test script", installed));
		assertEquals(
			Collections.singletonList(plugin),
			ExternalScriptLaunchController.findRequestedScripts(
				"test-internal", installed));
		assertTrue(ExternalScriptLaunchController.findRequestedScripts(
			"test script", installed).isEmpty());
	}

	@Test
	public void returnsEveryExactExternalMatchForAmbiguityDetection()
	{
		List<Plugin> matches = ExternalScriptLaunchController.findRequestedScripts(
			"Duplicate",
			Arrays.asList(new DuplicateOne(), new DuplicateTwo()));

		assertEquals(2, matches.size());
	}

	@Test
	public void excludesNonExternalAndHiddenPlugins()
	{
		assertTrue(ExternalScriptLaunchController.findRequestedScripts(
			"Excluded",
			Arrays.asList(new NonExternalPlugin(), new HiddenExternalPlugin()))
			.isEmpty());
	}

	@PluginDescriptor(
		name = "Test script",
		internalName = "test-internal",
		isExternal = true
	)
	private static final class TestPlugin extends Plugin
	{
	}

	@PluginDescriptor(name = "Duplicate", isExternal = true)
	private static final class DuplicateOne extends Plugin
	{
	}

	@PluginDescriptor(name = "Duplicate", isExternal = true)
	private static final class DuplicateTwo extends Plugin
	{
	}

	@PluginDescriptor(name = "Excluded")
	private static final class NonExternalPlugin extends Plugin
	{
	}

	@PluginDescriptor(name = "Excluded", isExternal = true, hidden = true)
	private static final class HiddenExternalPlugin extends Plugin
	{
	}
}
