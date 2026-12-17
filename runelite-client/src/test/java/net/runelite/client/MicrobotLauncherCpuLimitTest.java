package net.runelite.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.runelite.client.launcher.CpuLimitLaunchArguments;
import net.runelite.client.launcher.CpuLimitLaunchControl;
import net.runelite.client.launcher.DeferredExternalPluginsLaunchControl;
import net.runelite.client.launcher.DisableSoundsLaunchControl;
import net.runelite.client.launcher.DisableTrayIconLaunchControl;
import net.runelite.client.launcher.ScriptLaunchControl;
import net.runelite.client.launcher.StartupPolicyLaunchControl;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/** Exercises main with the native limiter and the game bootstrap replaced; never limits the test JVM. */
public class MicrobotLauncherCpuLimitTest
{
	@Test
	public void appliesCpuLimitBeforeStartupAndRemovesItFromTheBootstrapArguments() throws Exception
	{
		List<String> calls = new ArrayList<>();
		String recoveryPrompt = System.getProperty("microbot.recovery.prompt");
		try (MockedStatic<CpuLimitLaunchControl> cpu = mockStatic(CpuLimitLaunchControl.class);
			MockedStatic<DisableTrayIconLaunchControl> tray = mockStatic(DisableTrayIconLaunchControl.class);
			MockedStatic<DisableSoundsLaunchControl> sounds = mockStatic(DisableSoundsLaunchControl.class);
			MockedStatic<ScriptLaunchControl> script = mockStatic(ScriptLaunchControl.class);
			MockedStatic<DeferredExternalPluginsLaunchControl> external = mockStatic(DeferredExternalPluginsLaunchControl.class);
			MockedStatic<MicrobotBootstrap> bootstrap = mockStatic(MicrobotBootstrap.class))
		{
			cpu.when(() -> CpuLimitLaunchControl.apply(any(CpuLimitLaunchArguments.class))).thenAnswer(invocation ->
			{
				assertEquals(20, ((CpuLimitLaunchArguments) invocation.getArgument(0)).getCpuLimit());
				calls.add("cpu");
				return null;
			});
			tray.when(DisableTrayIconLaunchControl::apply).thenAnswer(invocation ->
			{
				calls.add("tray");
				return null;
			});
			sounds.when(() -> DisableSoundsLaunchControl.apply(true)).thenAnswer(invocation ->
			{
				calls.add("sounds");
				return null;
			});
			bootstrap.when(() -> MicrobotBootstrap.start(any(String[].class))).thenAnswer(invocation ->
			{
				List<String> forwarded = Arrays.asList((String[]) invocation.getArgument(0));
				assertEquals(3, forwarded.size());
				assertTrue(forwarded.contains("--noupdate"));
				assertTrue(forwarded.contains("--safe-mode"));
				assertTrue(forwarded.stream().anyMatch(value -> value.startsWith("--sessionfile=")));
				calls.add("bootstrap");
				return false;
			});

			MicrobotLauncher.main(new String[]{"--cpu-limit", "20", "--fps", "10", "--low-detail",
				"--disable-sounds", "--script", "ExampleScript", "--index", "12", "--safe-mode"});

			assertEquals(List.of("cpu", "tray", "sounds", "bootstrap"), calls);
			assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
		}
		finally
		{
			if (recoveryPrompt == null)
			{
				System.clearProperty("microbot.recovery.prompt");
			}
			else
			{
				System.setProperty("microbot.recovery.prompt", recoveryPrompt);
			}
		}
	}

	@Test
	public void cpuSetupFailureStopsBeforeAnyClientInitialization() throws Exception
	{
		RuntimeException failure = new IllegalStateException("Synthetic Windows CPU limit failure");
		try (MockedStatic<CpuLimitLaunchControl> cpu = mockStatic(CpuLimitLaunchControl.class);
			MockedStatic<DisableTrayIconLaunchControl> tray = mockStatic(DisableTrayIconLaunchControl.class);
			MockedStatic<MicrobotBootstrap> bootstrap = mockStatic(MicrobotBootstrap.class))
		{
			cpu.when(() -> CpuLimitLaunchControl.apply(any(CpuLimitLaunchArguments.class))).thenThrow(failure);
			try
			{
				MicrobotLauncher.main(new String[]{"--cpu-limit=20"});
				fail("A requested limit must not silently fail");
			}
			catch (IllegalStateException expected)
			{
				assertSame(failure, expected);
			}
			tray.verifyNoInteractions();
			bootstrap.verifyNoInteractions();
		}
	}
}
