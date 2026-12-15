package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.launcher.ScriptLaunchArguments;
import net.runelite.client.launcher.ScriptLaunchControl;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ClientUI;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.*;

public class ExternalScriptStartupHandoffTest
{
	private final DeferredExternalPluginCoordinator livePlugins = mock(DeferredExternalPluginCoordinator.class);
	private final ScriptControlToolbar toolbar = mock(ScriptControlToolbar.class);
	private final CompletableFuture<OperationResult> initialLoad = new CompletableFuture<>();
	private ExternalScriptLaunchController controller;

	@Before
	public void setUp()
	{
		PluginManager plugins = mock(PluginManager.class);
		MicrobotPluginManager microbotPlugins = mock(MicrobotPluginManager.class);
		when(plugins.getActivePlugins()).thenReturn(Collections.emptyList());
		when(microbotPlugins.getInstalledPlugins()).thenReturn(Collections.emptyList());
		when(livePlugins.getStartupCompletion()).thenReturn(initialLoad);
		when(livePlugins.rescan()).thenReturn(
			CompletableFuture.completedFuture(OperationResult.success("Refreshed")));
		when(toolbar.getState()).thenReturn(ScriptControlState.IDLE);
		controller = new ExternalScriptLaunchController(plugins, microbotPlugins,
			livePlugins, mock(ConfigManager.class), () -> null,
			mock(ClientToolbar.class), mock(ClientUI.class), toolbar);
		ScriptLaunchControl.apply(ScriptLaunchArguments.parse(new String[]{"--script", "Missing"}));
	}

	@After
	public void clearRequest() throws Exception
	{
		SwingUtilities.invokeAndWait(controller::shutDown);
		ScriptLaunchControl.consumeRequestedScript();
	}

	@Test
	public void pendingStartupDoesNotConsumeRequestOrRescan() throws Exception
	{
		SwingUtilities.invokeAndWait(controller::initialize);
		verify(livePlugins, never()).rescan();
		assertEquals("Missing", ScriptLaunchControl.consumeRequestedScript());
		verify(toolbar).setTransitioning(true);
	}

	@Test
	public void processesRequestExactlyOnceAfterInitialLoad() throws Exception
	{
		SwingUtilities.invokeAndWait(controller::initialize);
		SwingUtilities.invokeAndWait(controller::initialize);
		initialLoad.complete(OperationResult.success("Loaded"));
		flushEdt();
		flushEdt();
		verify(livePlugins, times(1)).rescan();
		assertNull(ScriptLaunchControl.consumeRequestedScript());
	}

	@Test
	public void shutdownDiscardsLateCompletionWithoutConsumingRequest() throws Exception
	{
		SwingUtilities.invokeAndWait(controller::initialize);
		SwingUtilities.invokeAndWait(controller::shutDown);
		initialLoad.complete(OperationResult.success("Loaded"));
		flushEdt();
		verify(livePlugins, never()).rescan();
		assertEquals("Missing", ScriptLaunchControl.consumeRequestedScript());
	}

	@Test
	public void failedStartupRestoresControlsWithoutStartingScript() throws Exception
	{
		SwingUtilities.invokeAndWait(controller::initialize);
		initialLoad.complete(OperationResult.failure("Cancelled"));
		flushEdt();
		verify(livePlugins, never()).rescan();
		verify(toolbar).setTransitioning(false);
		assertNull(ScriptLaunchControl.consumeRequestedScript());
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
