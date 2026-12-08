package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Arrays;
import java.util.List;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.Script;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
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
		runningScript = mock(Script.class);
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

	private static final class TestPlugin extends Plugin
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
