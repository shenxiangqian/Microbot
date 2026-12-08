package net.runelite.client.launcher;

import com.google.inject.Injector;
import java.awt.Frame;
import java.beans.PropertyChangeListener;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.RuneLite;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.ClientUI;

/** Applies and preserves a window title supplied to the application launcher. */
@Slf4j
public final class IndexLaunchControl
{
	private static final long TITLE_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(60);

	private IndexLaunchControl()
	{
	}

	public static void apply(IndexLaunchArguments arguments)
	{
		if (!arguments.hasIndex())
		{
			return;
		}

		Injector injector = RuneLite.getInjector();
		if (injector == null)
		{
			throw new IllegalStateException("RuneLite did not initialize its dependency injector.");
		}

		schedule(
			arguments.getIndex(),
			injector.getInstance(Client.class),
			injector.getInstance(ClientThread.class),
			ClientUI::getFrame,
			System::nanoTime);
	}

	static void schedule(
		String title,
		Client client,
		ClientThread clientThread,
		Supplier<? extends Frame> frameSupplier,
		LongSupplier nanoTime)
	{
		long startTime = nanoTime.getAsLong();
		clientThread.invokeLater(() ->
		{
			if (nanoTime.getAsLong() - startTime > TITLE_TIMEOUT_NANOS)
			{
				log.debug("Timed out waiting for the game engine before applying the window title");
				return true;
			}

			GameState gameState = client.getGameState();
			if (gameState == GameState.UNKNOWN || gameState == GameState.STARTING)
			{
				return false;
			}

			Frame frame = frameSupplier.get();
			if (frame == null)
			{
				return false;
			}

			SwingUtilities.invokeLater(() -> installTitleGuard(frame, title));
			return true;
		});
	}

	static void installTitleGuard(Frame frame, String title)
	{
		PropertyChangeListener listener = event ->
		{
			if (!title.equals(event.getNewValue()))
			{
				SwingUtilities.invokeLater(() -> restoreTitle(frame, title));
			}
		};

		frame.addPropertyChangeListener("title", listener);
		restoreTitle(frame, title);
	}

	private static void restoreTitle(Frame frame, String title)
	{
		if (!title.equals(frame.getTitle()))
		{
			frame.setTitle(title);
		}
	}
}
