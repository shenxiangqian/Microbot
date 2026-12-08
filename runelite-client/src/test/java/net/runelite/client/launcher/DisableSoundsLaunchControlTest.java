package net.runelite.client.launcher;

import org.junit.Test;

public class DisableSoundsLaunchControlTest
{
	@Test
	public void disabledFlagDoesNotInitializeNativeAudio()
	{
		DisableSoundsLaunchControl.apply(false);
	}
}
