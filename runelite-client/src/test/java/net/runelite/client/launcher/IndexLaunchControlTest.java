package net.runelite.client.launcher;

import java.awt.Frame;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class IndexLaunchControlTest
{
	@Test
	public void waitsForEngineThenInstallsStrictTitleGuard() throws Exception
	{
		Client client = mock(Client.class);
		ClientThread clientThread = mock(ClientThread.class);
		Frame frame = mock(Frame.class);
		AtomicLong nanoTime = new AtomicLong();
		ArgumentCaptor<BooleanSupplier> taskCaptor = ArgumentCaptor.forClass(BooleanSupplier.class);

		IndexLaunchControl.schedule("12", client, clientThread, () -> frame, nanoTime::get);
		verify(clientThread).invokeLater(taskCaptor.capture());

		when(client.getGameState()).thenReturn(GameState.STARTING);
		assertFalse(taskCaptor.getValue().getAsBoolean());
		verify(frame, never()).setTitle("12");

		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		assertTrue(taskCaptor.getValue().getAsBoolean());
		flushEdt();

		ArgumentCaptor<PropertyChangeListener> listenerCaptor =
			ArgumentCaptor.forClass(PropertyChangeListener.class);
		verify(frame).addPropertyChangeListener(eq("title"), listenerCaptor.capture());
		verify(frame).setTitle("12");

		when(frame.getTitle()).thenReturn("RuneLite - Player");
		listenerCaptor.getValue().propertyChange(
			new PropertyChangeEvent(frame, "title", "12", "RuneLite - Player"));
		flushEdt();
		verify(frame, times(2)).setTitle("12");
	}

	@Test
	public void stopsWaitingAfterSixtySeconds()
	{
		Client client = mock(Client.class);
		ClientThread clientThread = mock(ClientThread.class);
		Frame frame = mock(Frame.class);
		AtomicLong nanoTime = new AtomicLong();
		ArgumentCaptor<BooleanSupplier> taskCaptor = ArgumentCaptor.forClass(BooleanSupplier.class);

		IndexLaunchControl.schedule("12", client, clientThread, () -> frame, nanoTime::get);
		verify(clientThread).invokeLater(taskCaptor.capture());
		nanoTime.set(java.util.concurrent.TimeUnit.SECONDS.toNanos(61));

		assertTrue(taskCaptor.getValue().getAsBoolean());
		verify(client, never()).getGameState();
		verify(frame, never()).setTitle("12");
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
