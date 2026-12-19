package net.runelite.client.launcher;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class DisableSoundsLaunchControl
{
	private static WindowsProcessAudioMuteController controller;

	private DisableSoundsLaunchControl()
	{
	}

	public static synchronized void apply(boolean disableSounds)
	{
		if (!disableSounds || controller != null)
		{
			return;
		}

		try
		{
			controller = WindowsProcessAudioMuteController.start();
		}
		catch (RuntimeException | LinkageError failure)
		{
			log.warn("Unable to start Windows process audio mute ({}). Continuing without mute.",
				failure.getClass().getSimpleName());
		}
	}
}
