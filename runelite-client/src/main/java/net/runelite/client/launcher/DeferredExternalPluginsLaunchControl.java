package net.runelite.client.launcher;

import com.google.inject.Injector;
import java.awt.Frame;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.RuneLite;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.ui.ClientUI;

/** Starts external JAR discovery only after the main window and game engine are ready. */
@Slf4j
public final class DeferredExternalPluginsLaunchControl
{
	public static final String DEFER_PROPERTY = "microbot.external-plugins.defer-startup";
	private static final long TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(60);

	private DeferredExternalPluginsLaunchControl()
	{
	}

	public static void prepare()
	{
		System.setProperty(DEFER_PROPERTY, "true");
	}

	public static void apply(boolean restoreEnabledPlugins)
	{
		Injector injector = RuneLite.getInjector();
		if (injector == null)
		{
			log.warn("External plugins were not loaded: client initialization did not finish");
			return;
		}
		schedule(injector.getInstance(Client.class), injector.getInstance(ClientThread.class),
			injector.getInstance(DeferredExternalPluginCoordinator.class), ClientUI::getFrame,
			restoreEnabledPlugins, System::nanoTime);
	}

	public static void cancel(String reason)
	{
		Injector injector = RuneLite.getInjector();
		if (injector != null)
		{
			injector.getInstance(DeferredExternalPluginCoordinator.class).cancelDeferredStartup(reason);
		}
	}

	static ReadinessWait schedule(Client client, ClientThread clientThread,
		DeferredExternalPluginCoordinator plugins, Supplier<? extends Frame> frameSupplier,
		boolean restoreEnabledPlugins, LongSupplier nanoTime)
	{
		ReadinessWait wait = new ReadinessWait(client, clientThread, plugins,
			frameSupplier, restoreEnabledPlugins, nanoTime);
		SwingUtilities.invokeLater(wait::start);
		return wait;
	}

	static final class ReadinessWait extends WindowAdapter
	{
		private final Client client;
		private final ClientThread clientThread;
		private final DeferredExternalPluginCoordinator plugins;
		private final Supplier<? extends Frame> frameSupplier;
		private final boolean restoreEnabledPlugins;
		private final LongSupplier nanoTime;
		private final long startedAt;
		private Timer timer;
		private Frame frame;
		private boolean engineReady;
		private volatile boolean finished;

		private ReadinessWait(Client client, ClientThread clientThread,
			DeferredExternalPluginCoordinator plugins, Supplier<? extends Frame> frameSupplier,
			boolean restoreEnabledPlugins, LongSupplier nanoTime)
		{
			this.client = client;
			this.clientThread = clientThread;
			this.plugins = plugins;
			this.frameSupplier = frameSupplier;
			this.restoreEnabledPlugins = restoreEnabledPlugins;
			this.nanoTime = nanoTime;
			startedAt = nanoTime.getAsLong();
		}

		private void start()
		{
			if (finished)
			{
				return;
			}
			timer = new Timer(100, event -> pollReadiness());
			timer.start();
			clientThread.invokeLater(() ->
			{
				if (finished)
				{
					return true;
				}
				GameState state = client.getGameState();
				if (state == null || state == GameState.UNKNOWN || state == GameState.STARTING)
				{
					return false;
				}
				SwingUtilities.invokeLater(() ->
				{
					engineReady = true;
					pollReadiness();
				});
				return true;
			});
			pollReadiness();
		}

		void pollReadiness()
		{
			assert SwingUtilities.isEventDispatchThread();
			if (finished)
			{
				return;
			}
			if (nanoTime.getAsLong() - startedAt >= TIMEOUT_NANOS)
			{
				cancel("Timed out waiting for the main window and game engine; external plugins were not loaded.");
				return;
			}
			if (frame == null)
			{
				frame = frameSupplier.get();
				if (frame != null)
				{
					frame.addWindowListener(this);
				}
			}
			if (!engineReady || frame == null || !frame.isShowing())
			{
				return;
			}
			finish();
			log.info("Main window and game engine ready; loading external plugins");
			plugins.completeDeferredStartup(restoreEnabledPlugins).whenComplete((result, failure) ->
			{
				if (failure != null || result == null || !result.isSuccess())
				{
					log.warn("External plugin startup did not complete successfully; see the plugin loading log");
				}
			});
		}

		@Override
		public void windowClosing(WindowEvent event)
		{
			cancel("Client closed before external plugins were loaded.");
		}

		@Override
		public void windowClosed(WindowEvent event)
		{
			windowClosing(event);
		}

		private void cancel(String reason)
		{
			if (!finished)
			{
				finish();
				log.warn(reason);
				plugins.cancelDeferredStartup(reason);
			}
		}

		private void finish()
		{
			finished = true;
			if (timer != null)
			{
				timer.stop();
			}
			if (frame != null)
			{
				frame.removeWindowListener(this);
			}
		}
	}
}
