/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

final class ExternalScriptListEntry
{
	private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");

	private final Plugin plugin;
	private final PluginDescriptor descriptor;
	private final String installedVersion;
	private final boolean hasConfiguration;
	private final boolean active;
	private final String name;
	private final String description;
	private final String searchText;

	ExternalScriptListEntry(
		Plugin plugin,
		PluginDescriptor descriptor,
		String installedVersion,
		boolean hasConfiguration,
		boolean active)
	{
		this.plugin = plugin;
		this.descriptor = descriptor;
		this.installedVersion = installedVersion;
		this.hasConfiguration = hasConfiguration;
		this.active = active;
		name = plainText(descriptor.name());
		description = plainText(descriptor.description());
		searchText = String.join(" ",
			name,
			description,
			installedVersion,
			String.join(" ", descriptor.authors()),
			String.join(" ", descriptor.tags()),
			getInternalName(),
			plugin.getClass().getName()).toLowerCase(Locale.ENGLISH);
	}

	Plugin getPlugin()
	{
		return plugin;
	}

	String getName()
	{
		return name;
	}

	String getDescription()
	{
		return description;
	}

	String getInstalledVersion()
	{
		return installedVersion;
	}

	String getAuthors()
	{
		return String.join(", ", descriptor.authors());
	}

	String getTags()
	{
		return String.join(", ", descriptor.tags());
	}

	String getInternalName()
	{
		String internalName = descriptor.internalName();
		return internalName.isEmpty()
			? plugin.getClass().getSimpleName()
			: internalName;
	}

	String getClassName()
	{
		return plugin.getClass().getName();
	}

	boolean hasConfiguration()
	{
		return hasConfiguration;
	}

	boolean isActive()
	{
		return active;
	}

	boolean matches(String query)
	{
		String normalized = query == null
			? ""
			: query.trim().toLowerCase(Locale.ENGLISH);
		return normalized.isEmpty()
			|| Arrays.stream(normalized.split("\\s+"))
				.allMatch(searchText::contains);
	}

	private static String plainText(String value)
	{
		return value == null
			? ""
			: HTML_TAG.matcher(value).replaceAll("").trim();
	}
}
