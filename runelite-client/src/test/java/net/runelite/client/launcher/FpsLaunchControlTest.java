package net.runelite.client.launcher;

import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.fps.FpsPlugin;
import org.junit.Test;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

public class FpsLaunchControlTest
{
	@Test
	public void persistsGlobalLimitAndStartsFpsControl() throws Exception
	{
		FpsLaunchArguments arguments = FpsLaunchArguments.parse(new String[]{"--fps", "10"});
		ConfigManager configManager = mock(ConfigManager.class);
		PluginManager pluginManager = mock(PluginManager.class);
		FpsPlugin fpsPlugin = mock(FpsPlugin.class);

		FpsLaunchControl.apply(arguments, configManager, pluginManager, fpsPlugin);

		var ordered = inOrder(configManager, pluginManager);
		ordered.verify(configManager).setConfiguration("fpscontrol", "limitFps", true);
		ordered.verify(configManager).setConfiguration("fpscontrol", "maxFps", 10);
		ordered.verify(configManager).setConfiguration("fpscontrol", "maxFpsUnfocused", 10);
		ordered.verify(pluginManager).setPluginEnabled(fpsPlugin, true);
		ordered.verify(pluginManager).startPlugin(fpsPlugin, false);
		ordered.verify(configManager).sendConfig();
	}
}
