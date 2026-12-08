package net.runelite.client.launcher;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DisableTrayIconLaunchControlTest
{
	@Test
	public void replacesEnabledTrayIconConfiguration() throws Exception
	{
		Path configuration = Files.createTempFile("microbot-tray-icon", ".properties");
		try
		{
			Files.write(
				configuration,
				List.of("runelite.infoBoxVertical=false", "runelite.trayIcon=true"),
				StandardCharsets.UTF_8);

			DisableTrayIconLaunchControl.disableTrayIcon(configuration);

			assertEquals(
				List.of("runelite.infoBoxVertical=false", "runelite.trayIcon=false"),
				Files.readAllLines(configuration, StandardCharsets.UTF_8));
		}
		finally
		{
			Files.deleteIfExists(configuration);
		}
	}

	@Test
	public void addsMissingTrayIconConfiguration() throws Exception
	{
		Path configuration = Files.createTempFile("microbot-tray-icon", ".properties");
		try
		{
			Files.write(
				configuration,
				List.of("runelite.infoBoxVertical=false"),
				StandardCharsets.UTF_8);

			DisableTrayIconLaunchControl.disableTrayIcon(configuration);
			DisableTrayIconLaunchControl.disableTrayIcon(configuration);

			assertEquals(
				List.of("runelite.infoBoxVertical=false", "runelite.trayIcon=false"),
				Files.readAllLines(configuration, StandardCharsets.UTF_8));
		}
		finally
		{
			Files.deleteIfExists(configuration);
		}
	}
}
