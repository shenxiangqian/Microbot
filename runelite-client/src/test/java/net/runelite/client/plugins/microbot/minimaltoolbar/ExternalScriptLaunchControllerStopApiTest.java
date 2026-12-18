package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.ScriptPauseController;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ClientUI;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExternalScriptLaunchControllerStopApiTest
{
	@Test
	public void reportsWhenThereIsNoRunningScript() throws Exception
	{
		ExternalScriptLaunchController controller = newController(
			mock(PluginManager.class), mock(ScriptControlToolbar.class));

		assertEquals(
			ExternalScriptLaunchController.StopResult.NO_RUNNING_SCRIPT,
			controller.stopCurrentScriptAsync().get(5, TimeUnit.SECONDS));
	}

	@Test
	public void stopsManagedPluginOnEdtAndCompletesAfterToolbarSync() throws Exception
	{
		PluginManager pluginManager = mock(PluginManager.class);
		ScriptControlToolbar toolbar = mock(ScriptControlToolbar.class);
		when(pluginManager.getActivePlugins()).thenReturn(Collections.emptyList());
		when(toolbar.getState()).thenReturn(ScriptControlState.IDLE);

		ExternalScriptLaunchController controller = newController(pluginManager, toolbar);
		Plugin plugin = mock(Plugin.class);
		setField(controller, "initialized", true);
		setField(controller, "currentPlugin", plugin);

		AtomicBoolean stopRanOnEdt = new AtomicBoolean();
		doAnswer(invocation ->
		{
			stopRanOnEdt.set(SwingUtilities.isEventDispatchThread());
			return true;
		}).when(pluginManager).stopPlugin(plugin);

		try (MockedStatic<ScriptPauseController> pauseController =
			mockStatic(ScriptPauseController.class))
		{
			pauseController.when(ScriptPauseController::isPaused).thenReturn(false);

			CompletableFuture<ExternalScriptLaunchController.StopResult> result =
				controller.stopCurrentScriptAsync();

			assertEquals(
				ExternalScriptLaunchController.StopResult.STOPPED,
				result.get(5, TimeUnit.SECONDS));
		}

		assertTrue("PluginManager.stopPlugin must run on the EDT", stopRanOnEdt.get());
		verify(pluginManager).setPluginEnabled(plugin, false);
		verify(pluginManager).stopPlugin(plugin);
		verify(toolbar).setTransitioning(false);
	}

	private static ExternalScriptLaunchController newController(
		PluginManager pluginManager,
		ScriptControlToolbar toolbar)
	{
		MicrobotPluginManager microbotPluginManager = mock(MicrobotPluginManager.class);
		when(microbotPluginManager.getInstalledPlugins()).thenReturn(Collections.emptyList());
		return new ExternalScriptLaunchController(
			pluginManager,
			microbotPluginManager,
			mock(DeferredExternalPluginCoordinator.class),
			mock(ConfigManager.class),
			() -> null,
			mock(ClientToolbar.class),
			mock(ClientUI.class),
			toolbar);
	}

	private static void setField(Object target, String name, Object value) throws Exception
	{
		Field field = ExternalScriptLaunchController.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
