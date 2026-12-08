package net.runelite.client.launcher;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import net.runelite.client.RuneLite;

public final class DisableTrayIconLaunchControl
{
	private static final String TRAY_ICON_CONFIGURATION = "runelite.trayIcon";
	private static final String DISABLED_CONFIGURATION =
		TRAY_ICON_CONFIGURATION + "=false";
	private static final Path PROFILES_DIRECTORY =
		RuneLite.RUNELITE_DIR.toPath().resolve("microbot-profiles");
	private static final Path LEGACY_CONFIGURATION =
		RuneLite.RUNELITE_DIR.toPath().resolve("settings.properties");

	private DisableTrayIconLaunchControl()
	{
	}

	public static void apply() throws IOException
	{
		Files.createDirectories(PROFILES_DIRECTORY);
		Path lockPath = PROFILES_DIRECTORY.resolve("profiles.lck");

		try (FileChannel channel = FileChannel.open(
				lockPath,
				StandardOpenOption.CREATE,
				StandardOpenOption.WRITE);
			FileLock ignored = channel.lock())
		{
			disableTrayIcon(LEGACY_CONFIGURATION);
			try (DirectoryStream<Path> profiles =
				Files.newDirectoryStream(PROFILES_DIRECTORY, "*.properties"))
			{
				for (Path profile : profiles)
				{
					disableTrayIcon(profile);
				}
			}
		}
	}

	static void disableTrayIcon(Path configuration) throws IOException
	{
		List<String> lines = Files.exists(configuration)
			? new ArrayList<>(Files.readAllLines(configuration, StandardCharsets.UTF_8))
			: new ArrayList<>();

		boolean found = false;
		boolean changed = false;
		for (int index = 0; index < lines.size(); index++)
		{
			if (!isTrayIconConfiguration(lines.get(index)))
			{
				continue;
			}

			found = true;
			if (!DISABLED_CONFIGURATION.equals(lines.get(index).trim()))
			{
				lines.set(index, DISABLED_CONFIGURATION);
				changed = true;
			}
		}

		if (!found)
		{
			lines.add(DISABLED_CONFIGURATION);
			changed = true;
		}

		if (!changed)
		{
			return;
		}

		writeAtomically(configuration, lines);
	}

	private static boolean isTrayIconConfiguration(String line)
	{
		String value = line.trim();
		return value.startsWith(TRAY_ICON_CONFIGURATION + "=")
			|| value.startsWith(TRAY_ICON_CONFIGURATION + ":")
			|| value.startsWith(TRAY_ICON_CONFIGURATION + " ");
	}

	private static void writeAtomically(Path configuration, List<String> lines)
		throws IOException
	{
		Path parent = configuration.getParent();
		Files.createDirectories(parent);
		Path temporary = Files.createTempFile(parent, "microbot-tray-icon-", ".tmp");

		try
		{
			Files.write(
				temporary,
				lines,
				StandardCharsets.UTF_8,
				StandardOpenOption.TRUNCATE_EXISTING);
			try
			{
				Files.move(
					temporary,
					configuration,
					StandardCopyOption.REPLACE_EXISTING,
					StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException ex)
			{
				Files.move(
					temporary,
					configuration,
					StandardCopyOption.REPLACE_EXISTING);
			}
		}
		finally
		{
			Files.deleteIfExists(temporary);
		}
	}
}
