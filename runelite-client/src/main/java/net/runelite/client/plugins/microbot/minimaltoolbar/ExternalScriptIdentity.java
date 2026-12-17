/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.PluginEntry;

final class ExternalScriptIdentity
{
	private final String artifactId;
	private final String className;
	private final Path sourcePath;
	private final String displayName;

	private ExternalScriptIdentity(
		String artifactId,
		String className,
		Path sourcePath,
		String displayName)
	{
		this.artifactId = artifactId;
		this.className = className;
		this.sourcePath = normalize(sourcePath);
		this.displayName = displayName;
	}

	static ExternalScriptIdentity of(
		String artifactId,
		String className,
		Path sourcePath,
		String displayName)
	{
		return new ExternalScriptIdentity(
			artifactId,
			className,
			sourcePath,
			displayName);
	}

	static ExternalScriptIdentity find(
		Plugin plugin,
		List<PluginEntry> installedPlugins)
	{
		if (plugin == null)
		{
			return null;
		}

		String className = plugin.getClass().getName();
		for (PluginEntry entry : installedPlugins)
		{
			if (entry.getClassNames().contains(className))
			{
				return of(
					entry.getId(),
					className,
					entry.getSourcePath(),
					displayName(plugin));
			}
		}
		return null;
	}

	boolean matches(PluginEntry entry)
	{
		return matches(
			entry.getId(),
			entry.getSourcePath(),
			entry.getClassNames());
	}

	boolean matches(
		String candidateArtifactId,
		Path candidateSourcePath,
		List<String> candidateClassNames)
	{
		if (!candidateClassNames.contains(className))
		{
			return false;
		}
		return Objects.equals(artifactId, candidateArtifactId)
			|| Objects.equals(sourcePath, normalize(candidateSourcePath));
	}

	boolean matches(Plugin plugin)
	{
		return plugin != null
			&& className.equals(plugin.getClass().getName());
	}

	String getDisplayName()
	{
		return displayName;
	}

	String getArtifactId()
	{
		return artifactId;
	}

	private static String displayName(Plugin plugin)
	{
		PluginDescriptor descriptor =
			plugin.getClass().getAnnotation(PluginDescriptor.class);
		return descriptor == null || descriptor.name().isEmpty()
			? plugin.getClass().getSimpleName()
			: descriptor.name();
	}

	private static Path normalize(Path path)
	{
		return path == null ? null : path.toAbsolutePath().normalize();
	}
}
