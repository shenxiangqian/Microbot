package net.runelite.client.launcher;

import com.google.inject.Injector;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import net.runelite.client.RuneLite;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.PluginInstantiationException;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.lowmemory.LowMemoryConfig;
import net.runelite.client.plugins.lowmemory.LowMemoryPlugin;

/** Enables the Low Detail plugin when requested by the application launcher. */
public final class LowDetailLaunchControl
{
	private static final String LOW_DETAIL = "lowDetail";
	private static final String HIDE_LOWER_PLANES = "hideLowerPlanes";

	private LowDetailLaunchControl()
	{
	}

	public static void apply(LowDetailLaunchArguments arguments)
		throws InvocationTargetException, InterruptedException, PluginInstantiationException
	{
		if (!arguments.isLowDetail())
		{
			return;
		}

		Injector injector = RuneLite.getInjector();
		if (injector == null)
		{
			throw new IllegalStateException("RuneLite did not initialize its dependency injector.");
		}

		PluginManager pluginManager = injector.getInstance(PluginManager.class);
		LowMemoryPlugin lowMemoryPlugin = pluginManager.getPlugins().stream()
			.filter(LowMemoryPlugin.class::isInstance)
			.map(LowMemoryPlugin.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("Low Detail plugin was not loaded."));

		apply(
			arguments,
			injector.getInstance(ConfigManager.class),
			pluginManager,
			lowMemoryPlugin);
	}

	static void apply(
		LowDetailLaunchArguments arguments,
		ConfigManager configManager,
		PluginManager pluginManager,
		LowMemoryPlugin lowMemoryPlugin)
		throws InvocationTargetException, InterruptedException, PluginInstantiationException
	{
		if (!arguments.isLowDetail())
		{
			return;
		}

		AtomicReference<PluginInstantiationException> startFailure = new AtomicReference<>();
		Runnable configure = () ->
		{
			configManager.setConfiguration(LowMemoryConfig.GROUP, LOW_DETAIL, true);
			configManager.setConfiguration(LowMemoryConfig.GROUP, HIDE_LOWER_PLANES, true);
			pluginManager.setPluginEnabled(lowMemoryPlugin, true);
			try
			{
				pluginManager.startPlugin(lowMemoryPlugin, false);
			}
			catch (PluginInstantiationException ex)
			{
				startFailure.set(ex);
			}
		};

		if (SwingUtilities.isEventDispatchThread())
		{
			configure.run();
		}
		else
		{
			SwingUtilities.invokeAndWait(configure);
		}

		if (startFailure.get() != null)
		{
			throw startFailure.get();
		}

		configManager.sendConfig();
	}
}
