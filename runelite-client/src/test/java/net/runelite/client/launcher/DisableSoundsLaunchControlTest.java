package net.runelite.client.launcher;

import org.junit.Test;
import org.mockito.MockedStatic;

import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

public class DisableSoundsLaunchControlTest
{
	@Test
	public void disabledFlagDoesNotInitializeNativeAudio()
	{
		try (MockedStatic<WindowsProcessAudioMuteController> audio = mockStatic(WindowsProcessAudioMuteController.class))
		{
			DisableSoundsLaunchControl.apply(false);
			audio.verifyNoInteractions();
		}
	}

	@Test
	public void failedControllerStartupAllowsLaunchAndDoesNotLatchABrokenController()
	{
		try (MockedStatic<WindowsProcessAudioMuteController> audio = mockStatic(WindowsProcessAudioMuteController.class))
		{
			audio.when(WindowsProcessAudioMuteController::start)
				.thenThrow(new IllegalStateException("Unable to enable process audio mute"))
				.thenThrow(new UnsatisfiedLinkError("Unable to load JNA"));
			DisableSoundsLaunchControl.apply(true);
			DisableSoundsLaunchControl.apply(true);
			audio.verify(WindowsProcessAudioMuteController::start, times(2));
		}
	}
}
