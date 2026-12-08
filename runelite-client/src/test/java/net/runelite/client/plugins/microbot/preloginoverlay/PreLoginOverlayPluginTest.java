package net.runelite.client.plugins.microbot.preloginoverlay;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import net.runelite.api.GameState;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class PreLoginOverlayPluginTest
{
	@Test
	public void pluginIsVisibleMicrobotPluginAndDisabledByDefault()
		throws Exception
	{
		PluginDescriptor descriptor = PreLoginOverlayPlugin.class
			.getAnnotation(PluginDescriptor.class);
		assertNotNull(descriptor);
		assertFalse(descriptor.enabledByDefault());
		assertFalse(descriptor.hidden());
		assertTrue(Arrays.asList(descriptor.tags()).contains("microbot"));

		Constructor<PreLoginOverlayPlugin> constructor =
			PreLoginOverlayPlugin.class.getConstructor();
		assertNotNull(constructor.newInstance());
	}

	@Test
	public void bridgeOnlyRunsAfterClientStartsAndBeforeLoggedIn()
	{
		assertFalse(PreLoginOverlayController.shouldRender(GameState.UNKNOWN));
		assertFalse(PreLoginOverlayController.shouldRender(GameState.STARTING));
		assertFalse(PreLoginOverlayController.shouldRender(GameState.LOGGED_IN));
		assertTrue(PreLoginOverlayController.shouldRender(GameState.LOGIN_SCREEN));
		assertTrue(PreLoginOverlayController.shouldRender(GameState.LOGGING_IN));
		assertTrue(PreLoginOverlayController.shouldRender(GameState.CONNECTION_LOST));
	}

	@Test
	public void transparentPaneNeverConsumesGameInput()
	{
		PreLoginOverlayPane pane = new PreLoginOverlayPane();
		assertFalse(pane.isOpaque());
		assertFalse(pane.isFocusable());
		assertFalse(pane.contains(10, 10));
	}
}
