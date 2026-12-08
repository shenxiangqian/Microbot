package net.runelite.client.launcher;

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

		controller = WindowsProcessAudioMuteController.start();
	}
}
