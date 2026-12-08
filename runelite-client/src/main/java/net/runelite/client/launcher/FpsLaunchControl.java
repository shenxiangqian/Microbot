package net.runelite.client.launcher;

import com.google.inject.Injector;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import net.runelite.client.RuneLite;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.PluginInstantiationException;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.fps.FpsPlugin;

/** Applies an FPS Control configuration supplied to the application launcher. */
public final class FpsLaunchControl
{
	private static final String CONFIG_GROUP = "fpscontrol";
	private static final String LIMIT_FPS = "limitFps";
	private static final String MAX_FPS = "maxFps";
	private static final String MAX_FPS_UNFOCUSED = "maxFpsUnfocused";

	private FpsLaunchControl()
	{
	}

	public static void apply(FpsLaunchArguments arguments)
		throws InvocationTargetException, InterruptedException, PluginInstantiationException
	{
		if (!arguments.hasFps())
		{
			return;
		}

		Injector injector = RuneLite.getInjector();
		if (injector == null)
		{
			throw new IllegalStateException("RuneLite did not initialize its dependency injector.");
		}

		PluginManager pluginManager = injector.getInstance(PluginManager.class);
		FpsPlugin fpsPlugin = pluginManager.getPlugins().stream()
			.filter(FpsPlugin.class::isInstance)
			.map(FpsPlugin.class::cast)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("FPS Control plugin was not loaded."));

		apply(
			arguments,
			injector.getInstance(ConfigManager.class),
			pluginManager,
			fpsPlugin);
	}

	static void apply(
		FpsLaunchArguments arguments,
		ConfigManager configManager,
		PluginManager pluginManager,
		FpsPlugin fpsPlugin)
		throws InvocationTargetException, InterruptedException, PluginInstantiationException
	{
		AtomicReference<PluginInstantiationException> startFailure = new AtomicReference<>();
		Runnable configure = () ->
		{
			int fps = arguments.getFps();
			configManager.setConfiguration(CONFIG_GROUP, LIMIT_FPS, true);
			configManager.setConfiguration(CONFIG_GROUP, MAX_FPS, fps);
			configManager.setConfiguration(CONFIG_GROUP, MAX_FPS_UNFOCUSED, fps);
			pluginManager.setPluginEnabled(fpsPlugin, true);
			try
			{
				pluginManager.startPlugin(fpsPlugin, false);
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
