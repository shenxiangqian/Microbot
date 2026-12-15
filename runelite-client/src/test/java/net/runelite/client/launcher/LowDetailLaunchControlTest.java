package net.runelite.client.launcher;

import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.lowmemory.LowMemoryPlugin;
import org.junit.Test;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

public class LowDetailLaunchControlTest
{
	@Test
	public void persistsLowDetailAndStartsPlugin() throws Exception
	{
		LowDetailLaunchArguments arguments = LowDetailLaunchArguments.parse(new String[]{"--low-detail"});
		ConfigManager configManager = mock(ConfigManager.class);
		PluginManager pluginManager = mock(PluginManager.class);
		LowMemoryPlugin lowMemoryPlugin = mock(LowMemoryPlugin.class);

		LowDetailLaunchControl.apply(arguments, configManager, pluginManager, lowMemoryPlugin);

		var ordered = inOrder(configManager, pluginManager);
		ordered.verify(configManager).setConfiguration("lowmemory", "lowDetail", true);
		ordered.verify(configManager).setConfiguration("lowmemory", "hideLowerPlanes", true);
		ordered.verify(pluginManager).setPluginEnabled(lowMemoryPlugin, true);
		ordered.verify(pluginManager).startPlugin(lowMemoryPlugin, false);
		ordered.verify(configManager).sendConfig();
	}

	@Test
	public void absentFlagPreservesSavedDetailSettings() throws Exception
	{
		ConfigManager configManager = mock(ConfigManager.class);
		PluginManager pluginManager = mock(PluginManager.class);
		LowMemoryPlugin lowMemoryPlugin = mock(LowMemoryPlugin.class);

		LowDetailLaunchControl.apply(LowDetailLaunchArguments.parse(new String[0]),
			configManager, pluginManager, lowMemoryPlugin);

		verifyNoInteractions(configManager, pluginManager, lowMemoryPlugin);
	}
}
