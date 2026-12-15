package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.Script;
import net.runelite.client.plugins.microbot.externalplugins.PluginResources;
import net.runelite.client.plugins.microbot.shortestpath.ShortestPathPlugin;
import net.runelite.client.plugins.microbot.shortestpath.ShortestPathScript;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class ScriptOverlayLocatorTest
{
	private PluginManager pluginManager;
	private OverlayManager overlayManager;
	private Script runningScript;

	@Before
	public void setUp()
	{
		pluginManager = mock(PluginManager.class);
		overlayManager = mock(OverlayManager.class);
		runningScript = mock(ShortestPathScript.class);
		when(runningScript.isRunning()).thenReturn(true);
	}

	@Test
	public void discoversDynamicOverlayReferencedByRunningScriptPlugin()
	{
		TestOverlay canvas = new TestOverlay(null, OverlayPosition.DYNAMIC);
		TestOverlay panel = new TestOverlay(null, OverlayPosition.TOP_LEFT);
		TestPlugin plugin = new TestPlugin(runningScript, canvas, panel);
		when(pluginManager.getPlugins()).thenReturn(List.of(plugin));
		when(pluginManager.isPluginActive(plugin)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(Arrays.asList(canvas, panel));

		ScriptOverlayLocator locator = new ScriptOverlayLocator(
			pluginManager,
			overlayManager);
		List<Overlay> overlays = locator.findActiveScriptOverlays();

		assertEquals(1, overlays.size());
		assertSame(canvas, overlays.get(0));
	}

	@Test
	public void discoversOverlayWhoseOwnerWasPassedToOverlayBase()
	{
		TestPlugin plugin = new TestPlugin(runningScript, null, null);
		TestOverlay canvas = new TestOverlay(plugin, OverlayPosition.DYNAMIC);
		when(pluginManager.getPlugins()).thenReturn(List.of(plugin));
		when(pluginManager.isPluginActive(plugin)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(canvas));

		ScriptOverlayLocator locator = new ScriptOverlayLocator(
			pluginManager,
			overlayManager);
		locator.setPreferredScript(runningScript);

		assertSame(canvas, locator.findActiveScriptOverlays().get(0));
	}

	@Test
	public void ignoresWebWalkerEvenWhenItIsThePreferredScript() throws Exception
	{
		ShortestPathPlugin service = webWalkerService();
		TestOverlay canvas = new TestOverlay(service, OverlayPosition.DYNAMIC);
		when(pluginManager.getPlugins()).thenReturn(List.of(service));
		when(pluginManager.isPluginActive(service)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(canvas));
		ScriptOverlayLocator locator = new ScriptOverlayLocator(pluginManager, overlayManager);

		assertTrue(locator.findActiveScriptOverlays().isEmpty());
		locator.setPreferredScript(runningScript);
		assertTrue(locator.findActiveScriptOverlays().isEmpty());
	}

	@Test
	public void webWalkerCannotClaimCanvasThroughExternalScriptRegistry()
	{
		ShortestPathPlugin service = mock(ShortestPathPlugin.class);
		TestOverlay canvas = new TestOverlay(service, OverlayPosition.DYNAMIC);
		when(pluginManager.getPlugins()).thenReturn(List.of(service));
		when(pluginManager.isPluginActive(service)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(canvas));
		try (MockedStatic<PluginResources> resources = mockStatic(PluginResources.class))
		{
			resources.when(() -> PluginResources.hasRunningScript(service.getClass().getClassLoader()))
				.thenReturn(true);
			ScriptOverlayLocator locator = new ScriptOverlayLocator(pluginManager, overlayManager);
			assertTrue(locator.findActiveScriptOverlays().isEmpty());
		}
	}

	@Test
	public void discoversHiddenUserScriptInsteadOfWebWalkerAndHandlesRestart() throws Exception
	{
		ShortestPathPlugin service = webWalkerService();
		TestOverlay serviceCanvas = new TestOverlay(service, OverlayPosition.DYNAMIC);
		Script userScript = mock(Script.class);
		when(userScript.isRunning()).thenReturn(true);
		TestOverlay userCanvas = new TestOverlay(null, OverlayPosition.DYNAMIC);
		HiddenScriptPlugin userPlugin = new HiddenScriptPlugin(userScript, userCanvas);
		when(pluginManager.getPlugins()).thenReturn(List.of(service, userPlugin));
		when(pluginManager.isPluginActive(service)).thenReturn(true);
		when(pluginManager.isPluginActive(userPlugin)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(serviceCanvas, userCanvas));
		ScriptOverlayLocator locator = new ScriptOverlayLocator(pluginManager, overlayManager);
		locator.setPreferredScript(runningScript);

		assertEquals(List.of(userCanvas), locator.findActiveScriptOverlays());
		when(userScript.isRunning()).thenReturn(false);
		assertTrue(locator.findActiveScriptOverlays().isEmpty());
		when(userScript.isRunning()).thenReturn(true);
		assertEquals(List.of(userCanvas), locator.findActiveScriptOverlays());
		when(pluginManager.isPluginActive(userPlugin)).thenReturn(false);
		assertTrue(locator.findActiveScriptOverlays().isEmpty());
	}

	@Test
	public void alwaysOnUserScriptRemainsEligible()
	{
		TestOverlay canvas = new TestOverlay(null, OverlayPosition.DYNAMIC);
		AlwaysOnPlugin plugin = new AlwaysOnPlugin(runningScript, canvas);
		when(pluginManager.getPlugins()).thenReturn(List.of(plugin));
		when(pluginManager.isPluginActive(plugin)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(canvas));
		ScriptOverlayLocator locator = new ScriptOverlayLocator(pluginManager, overlayManager);

		assertEquals(List.of(canvas), locator.findActiveScriptOverlays());
	}

	private ShortestPathPlugin webWalkerService() throws Exception
	{
		ShortestPathPlugin service = mock(ShortestPathPlugin.class);
		Field field = ShortestPathPlugin.class.getDeclaredField("shortestPathScript");
		field.setAccessible(true);
		field.set(service, runningScript);
		return service;
	}

	@Test
	public void stillDiscoversExternalScriptThroughResourceRegistry()
	{
		TestOverlay canvas = new TestOverlay(null, OverlayPosition.DYNAMIC);
		TestPlugin plugin = new TestPlugin(null, canvas, null);
		when(pluginManager.getPlugins()).thenReturn(List.of(plugin));
		when(pluginManager.isPluginActive(plugin)).thenReturn(true);
		when(overlayManager.getOverlays()).thenReturn(List.of(canvas));
		try (MockedStatic<PluginResources> resources = mockStatic(PluginResources.class))
		{
			resources.when(() -> PluginResources.hasRunningScript(plugin.getClass().getClassLoader()))
				.thenReturn(true);
			ScriptOverlayLocator locator = new ScriptOverlayLocator(pluginManager, overlayManager);
			assertEquals(List.of(canvas), locator.findActiveScriptOverlays());
		}
	}

	private static class TestPlugin extends Plugin
	{
		private final Script script;
		private final Overlay canvas;
		private final Overlay panel;

		private TestPlugin(Script script, Overlay canvas, Overlay panel)
		{
			this.script = script;
			this.canvas = canvas;
			this.panel = panel;
		}
	}

	@PluginDescriptor(name = "Always-on user script", alwaysOn = true, isExternal = true)
	private static final class AlwaysOnPlugin extends TestPlugin
	{
		private AlwaysOnPlugin(Script script, Overlay canvas)
		{
			super(script, canvas, null);
		}
	}

	@PluginDescriptor(name = "Hidden user script", hidden = true)
	private static final class HiddenScriptPlugin extends TestPlugin
	{
		private HiddenScriptPlugin(Script script, Overlay canvas)
		{
			super(script, canvas, null);
		}
	}

	private static final class TestOverlay extends Overlay
	{
		private TestOverlay(Plugin plugin, OverlayPosition position)
		{
			super(plugin);
			setPosition(position);
		}

		@Override
		public Dimension render(Graphics2D graphics)
		{
			return null;
		}
	}
}
