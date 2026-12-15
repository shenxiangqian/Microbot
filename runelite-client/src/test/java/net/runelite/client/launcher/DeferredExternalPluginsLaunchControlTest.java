package net.runelite.client.launcher;

import java.awt.Frame;
import java.awt.event.WindowEvent;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class DeferredExternalPluginsLaunchControlTest
{
	private final Client client = mock(Client.class);
	private final ClientThread clientThread = mock(ClientThread.class);
	private final DeferredExternalPluginCoordinator plugins = mock(DeferredExternalPluginCoordinator.class);
	private final Frame frame = mock(Frame.class);
	private final AtomicLong clock = new AtomicLong();
	private DeferredExternalPluginsLaunchControl.ReadinessWait wait;
	private BooleanSupplier engineTask;

	@Before
	public void setUp()
	{
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(plugins.completeDeferredStartup(anyBoolean()))
			.thenReturn(CompletableFuture.completedFuture(OperationResult.success("Loaded")));
	}

	@After
	public void stopTimer() throws Exception
	{
		if (wait != null)
		{
			SwingUtilities.invokeAndWait(() -> wait.windowClosing(null));
		}
	}

	private void schedule(boolean restore) throws Exception
	{
		wait = DeferredExternalPluginsLaunchControl.schedule(client, clientThread,
			plugins, () -> frame, restore, clock::get);
		flushEdt();
		ArgumentCaptor<BooleanSupplier> task = ArgumentCaptor.forClass(BooleanSupplier.class);
		verify(clientThread).invokeLater(task.capture());
		engineTask = task.getValue();
	}

	@Test
	public void waitsForVisibleWindowAfterEngineBecomesReady() throws Exception
	{
		schedule(true);
		assertTrue(engineTask.getAsBoolean());
		flushEdt();
		verify(plugins, never()).completeDeferredStartup(anyBoolean());
		when(frame.isShowing()).thenReturn(true);
		SwingUtilities.invokeAndWait(wait::pollReadiness);
		verify(plugins).completeDeferredStartup(true);
		SwingUtilities.invokeAndWait(wait::pollReadiness);
		verify(plugins, times(1)).completeDeferredStartup(true);
	}

	@Test
	public void visibleWindowStillWaitsForGameEngine() throws Exception
	{
		when(frame.isShowing()).thenReturn(true);
		schedule(false);
		verify(plugins, never()).completeDeferredStartup(anyBoolean());
		when(client.getGameState()).thenReturn(GameState.STARTING);
		assertFalse(engineTask.getAsBoolean());
		verify(plugins, never()).completeDeferredStartup(anyBoolean());
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		assertTrue(engineTask.getAsBoolean());
		flushEdt();
		verify(plugins).completeDeferredStartup(false);
	}

	@Test
	public void cancelsAfterDeadlineEvenWhenEngineNeverProcessesCallbacks() throws Exception
	{
		schedule(true);
		clock.set(TimeUnit.SECONDS.toNanos(61));
		SwingUtilities.invokeAndWait(wait::pollReadiness);
		verify(plugins).cancelDeferredStartup(anyString());
		assertTrue(engineTask.getAsBoolean());
		when(frame.isShowing()).thenReturn(true);
		SwingUtilities.invokeAndWait(wait::pollReadiness);
		verify(plugins, never()).completeDeferredStartup(anyBoolean());
	}

	@Test
	public void closingWindowPreventsLatePluginLoad() throws Exception
	{
		schedule(true);
		SwingUtilities.invokeAndWait(() -> wait.windowClosing(mock(WindowEvent.class)));
		assertTrue(engineTask.getAsBoolean());
		when(frame.isShowing()).thenReturn(true);
		SwingUtilities.invokeAndWait(wait::pollReadiness);
		verify(plugins, times(1)).cancelDeferredStartup(anyString());
		verify(plugins, never()).completeDeferredStartup(anyBoolean());
		verify(frame).removeWindowListener(wait);
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
