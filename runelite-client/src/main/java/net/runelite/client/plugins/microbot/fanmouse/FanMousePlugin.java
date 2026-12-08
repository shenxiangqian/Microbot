package net.runelite.client.plugins.microbot.fanmouse;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.devtools.DevToolsPlugin;
import net.runelite.client.plugins.devtools.MicrobotMouseOverlay;
import net.runelite.client.plugins.microbot.util.input.CanvasInputListener;
import net.runelite.client.plugins.microbot.util.input.InputArbiter;
import net.runelite.client.ui.overlay.OverlayManager;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Fan Mouse Cursor",
	description = "Replaces the game cursor with a rotating fan and smooth trail",
	tags = {"mouse", "cursor", "fan", "microbot"}
)
public class FanMousePlugin extends Plugin
{
	@Inject
	private OverlayManager overlayManager;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private FanMouseOverlay overlay;

	@Inject
	private FanMouseState state;

	private final Set<MicrobotMouseOverlay> suppressedOverlays =
		Collections.newSetFromMap(new IdentityHashMap<>());

	private boolean previousInputArbiterDisabled;
	private boolean overlayAdded;
	private boolean running;

	public FanMousePlugin()
	{
	}

	FanMousePlugin(
		OverlayManager overlayManager,
		PluginManager pluginManager,
		FanMouseOverlay overlay,
		FanMouseState state)
	{
		this.overlayManager = overlayManager;
		this.pluginManager = pluginManager;
		this.overlay = overlay;
		this.state = state;
	}

	@Override
	protected void startUp()
	{
		previousInputArbiterDisabled = InputArbiter.isDisabled();
		try
		{
			InputArbiter.setDisabled(true);
			CanvasInputListener.attach();
			state.start();
			overlay.resetTrail();
			overlayAdded = overlayManager.add(overlay);
			running = true;
			suppressActiveDevToolsMouseOverlays();
		}
		catch (RuntimeException | Error ex)
		{
			rollbackStartUp();
			throw ex;
		}
	}

	@Override
	protected void shutDown()
	{
		running = false;
		if (overlayAdded)
		{
			overlayManager.remove(overlay);
			overlayAdded = false;
		}
		overlay.resetTrail();
		state.stop();
		restoreActiveDevToolsMouseOverlays();
		InputArbiter.setDisabled(previousInputArbiterDisabled);
	}

	@Subscribe
	public void onPluginChanged(PluginChanged event)
	{
		if (!running || !event.isLoaded() || !(event.getPlugin() instanceof DevToolsPlugin))
		{
			return;
		}
		suppressDevToolsMouseOverlay((DevToolsPlugin) event.getPlugin());
	}

	private void suppressActiveDevToolsMouseOverlays()
	{
		for (Plugin plugin : pluginManager.getActivePlugins())
		{
			if (plugin instanceof DevToolsPlugin)
			{
				suppressDevToolsMouseOverlay((DevToolsPlugin) plugin);
			}
		}
	}

	private void suppressDevToolsMouseOverlay(DevToolsPlugin devToolsPlugin)
	{
		MicrobotMouseOverlay originalOverlay = devToolsPlugin.getMicrobotMouseOverlay();
		if (originalOverlay != null && overlayManager.remove(originalOverlay))
		{
			suppressedOverlays.add(originalOverlay);
		}
	}

	private void restoreActiveDevToolsMouseOverlays()
	{
		for (Plugin plugin : pluginManager.getActivePlugins())
		{
			if (plugin instanceof DevToolsPlugin)
			{
				MicrobotMouseOverlay originalOverlay =
					((DevToolsPlugin) plugin).getMicrobotMouseOverlay();
				if (suppressedOverlays.contains(originalOverlay))
				{
					overlayManager.add(originalOverlay);
				}
			}
		}
		suppressedOverlays.clear();
	}

	private void rollbackStartUp()
	{
		running = false;
		if (overlayAdded)
		{
			overlayManager.remove(overlay);
			overlayAdded = false;
		}
		overlay.resetTrail();
		state.stop();
		restoreActiveDevToolsMouseOverlays();
		InputArbiter.setDisabled(previousInputArbiterDisabled);
	}
}
