/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.Script;
import net.runelite.client.plugins.microbot.externalplugins.PluginResources;
import net.runelite.client.plugins.microbot.shortestpath.ShortestPathPlugin;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;

@Slf4j
@Singleton
final class ScriptOverlayLocator
{
	private final PluginManager pluginManager;
	private final OverlayManager overlayManager;
	private volatile Script preferredScript;

	@Inject
	ScriptOverlayLocator(
		PluginManager pluginManager,
		OverlayManager overlayManager)
	{
		this.pluginManager = pluginManager;
		this.overlayManager = overlayManager;
	}

	void setPreferredScript(Script script)
	{
		preferredScript = script;
	}

	void clearPreferredScript()
	{
		preferredScript = null;
	}

	List<Overlay> findActiveScriptOverlays()
	{
		ScriptOwner owner = findScriptOwner();
		if (owner == null)
		{
			return Collections.emptyList();
		}

		Set<Overlay> referenced = readReferencedOverlays(owner.plugin);
		List<Overlay> registered;
		synchronized (overlayManager)
		{
			registered = new ArrayList<>(overlayManager.getOverlays());
		}

		List<Overlay> result = new ArrayList<>();
		for (Overlay overlay : registered)
		{
			if (isDynamic(overlay)
				&& belongsTo(owner.plugin, overlay, referenced))
			{
				result.add(overlay);
			}
		}
		return result;
	}

	private ScriptOwner findScriptOwner()
	{
		Script preferred = preferredScript;
		if (preferred != null && preferred.isRunning())
		{
			Plugin plugin = findOwner(preferred);
			if (plugin != null)
			{
				return new ScriptOwner(plugin);
			}
		}

		for (Plugin plugin : pluginManager.getPlugins())
		{
			if (!isScriptOwnerCandidate(plugin))
			{
				continue;
			}
			Script running = findRunningScript(plugin);
			if (running != null)
			{
				preferredScript = running;
				return new ScriptOwner(plugin);
			}
			if (PluginResources.hasRunningScript(
				plugin.getClass().getClassLoader()))
			{
				return new ScriptOwner(plugin);
			}
		}

		preferredScript = null;
		return null;
	}

	private Plugin findOwner(Script script)
	{
		for (Plugin plugin : pluginManager.getPlugins())
		{
			if (isScriptOwnerCandidate(plugin)
				&& containsScript(plugin, script))
			{
				return plugin;
			}
		}
		return null;
	}

	private boolean isScriptOwnerCandidate(Plugin plugin)
	{
		// Web Walker's service loop stays alive without a user script or a path to draw.
		// Visibility and alwaysOn flags do not distinguish services from user scripts.
		return !(plugin instanceof ShortestPathPlugin) && pluginManager.isPluginActive(plugin);
	}

	private static Script findRunningScript(Plugin plugin)
	{
		for (Field field : fields(plugin.getClass()))
		{
			if (!Script.class.isAssignableFrom(field.getType()))
			{
				continue;
			}
			Script script = read(field, plugin, Script.class);
			if (script != null && script.isRunning())
			{
				return script;
			}
		}
		return null;
	}

	private static boolean containsScript(Plugin plugin, Script expected)
	{
		for (Field field : fields(plugin.getClass()))
		{
			if (Script.class.isAssignableFrom(field.getType())
				&& read(field, plugin, Script.class) == expected)
			{
				return true;
			}
		}
		return false;
	}

	private static Set<Overlay> readReferencedOverlays(Plugin plugin)
	{
		Set<Overlay> overlays = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Field field : fields(plugin.getClass()))
		{
			Object value = read(field, plugin, Object.class);
			collectOverlays(value, overlays);
		}
		return overlays;
	}

	private static void collectOverlays(Object value, Set<Overlay> result)
	{
		if (value instanceof Overlay)
		{
			result.add((Overlay) value);
		}
		else if (value instanceof Collection)
		{
			for (Object item : (Collection<?>) value)
			{
				if (item instanceof Overlay)
				{
					result.add((Overlay) item);
				}
			}
		}
		else if (value != null && value.getClass().isArray())
		{
			for (int i = 0; i < Array.getLength(value); i++)
			{
				Object item = Array.get(value, i);
				if (item instanceof Overlay)
				{
					result.add((Overlay) item);
				}
			}
		}
	}

	private static boolean belongsTo(
		Plugin plugin,
		Overlay overlay,
		Set<Overlay> referenced)
	{
		if (overlay.getPlugin() == plugin || referenced.contains(overlay))
		{
			return true;
		}

		PluginDescriptor descriptor = plugin.getClass().getAnnotation(PluginDescriptor.class);
		if (descriptor != null && descriptor.isExternal()
			&& overlay.getClass().getClassLoader() == plugin.getClass().getClassLoader())
		{
			return true;
		}

		Package pluginPackage = plugin.getClass().getPackage();
		Package overlayPackage = overlay.getClass().getPackage();
		return overlay.getPlugin() == null
			&& pluginPackage != null
			&& overlayPackage != null
			&& (overlayPackage.getName().equals(pluginPackage.getName())
				|| overlayPackage.getName().startsWith(pluginPackage.getName() + "."));
	}

	private static boolean isDynamic(Overlay overlay)
	{
		OverlayPosition preferred = overlay.getPreferredPosition();
		return preferred == OverlayPosition.DYNAMIC
			|| (preferred == null && overlay.getPosition() == OverlayPosition.DYNAMIC);
	}

	private static List<Field> fields(Class<?> type)
	{
		List<Field> fields = new ArrayList<>();
		for (Class<?> current = type;
			current != null && current != Plugin.class;
			current = current.getSuperclass())
		{
			Collections.addAll(fields, current.getDeclaredFields());
		}
		return fields;
	}

	private static <T> T read(Field field, Object target, Class<T> type)
	{
		try
		{
			field.setAccessible(true);
			Object value = field.get(target);
			return type.isInstance(value) ? type.cast(value) : null;
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			log.debug(
				"Could not inspect field {} of {}",
				field.getName(),
				target.getClass().getSimpleName());
			return null;
		}
	}

	private static final class ScriptOwner
	{
		private final Plugin plugin;

		private ScriptOwner(Plugin plugin)
		{
			this.plugin = plugin;
		}
	}
}
