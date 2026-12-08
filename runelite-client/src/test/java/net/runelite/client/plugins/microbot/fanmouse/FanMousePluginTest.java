package net.runelite.client.plugins.microbot.fanmouse;

import java.util.Collections;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.devtools.DevToolsPlugin;
import net.runelite.client.plugins.devtools.MicrobotMouseOverlay;
import net.runelite.client.plugins.microbot.util.input.InputArbiter;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class FanMousePluginTest
{
	private OverlayManager overlayManager;
	private PluginManager pluginManager;
	private FanMouseOverlay overlay;
	private FanMouseState state;
	private DevToolsPlugin devToolsPlugin;
	private MicrobotMouseOverlay originalOverlay;
	private FanMousePlugin plugin;

	@Before
	public void setUp()
	{
		InputArbiter.resetForTest();
		overlayManager = mock(OverlayManager.class);
		pluginManager = mock(PluginManager.class);
		overlay = mock(FanMouseOverlay.class);
		state = new FanMouseState();
		devToolsPlugin = mock(DevToolsPlugin.class);
		originalOverlay = mock(MicrobotMouseOverlay.class);
		when(devToolsPlugin.getMicrobotMouseOverlay()).thenReturn(originalOverlay);
		when(pluginManager.getActivePlugins()).thenReturn(
			Collections.singletonList(devToolsPlugin));
		when(overlayManager.add(overlay)).thenReturn(true);
		when(overlayManager.remove(originalOverlay)).thenReturn(true);
		plugin = new FanMousePlugin(
			overlayManager,
			pluginManager,
			overlay,
			state);
	}

	@After
	public void tearDown()
	{
		InputArbiter.resetForTest();
	}

	@Test
	public void pluginManagerCanUsePublicNoArgConstructor() throws Exception
	{
		assertNotNull(FanMousePlugin.class.getDeclaredConstructor().newInstance());
	}

	@Test
	public void startAndStopManageVisualResources()
	{
		assertFalse(InputArbiter.isDisabled());

		plugin.startUp();
		assertTrue(InputArbiter.isDisabled());
		verify(overlayManager).add(overlay);
		verify(overlayManager).remove(originalOverlay);

		plugin.shutDown();
		assertFalse(InputArbiter.isDisabled());
		verify(overlayManager).remove(overlay);
		verify(overlayManager).add(originalOverlay);
	}

	@Test
	public void devToolsRestartIsSuppressedAgain()
	{
		when(pluginManager.getActivePlugins()).thenReturn(Collections.emptyList());
		plugin.startUp();

		plugin.onPluginChanged(new PluginChanged(devToolsPlugin, true));
		verify(overlayManager).remove(originalOverlay);

		plugin.shutDown();
	}

	@Test
	public void existingDisabledInputArbiterStateIsRestored()
	{
		InputArbiter.setDisabled(true);
		plugin.startUp();
		plugin.shutDown();

		assertTrue(InputArbiter.isDisabled());
	}
}
