package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.swing.JDialog;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.rs.auth.JagexAuthClient;
import net.runelite.client.ui.ClientUI;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Jagex Character Lookup",
	description = "弹窗输入账号列表，逐条登录世界 361 并显示结果和 loginIndex",
	tags = {"microbot", "jagex", "session", "character", "lookup"},
	version = "1.5.2",
	enabledByDefault = false
)
public class JagexCharacterLookupPlugin extends Plugin
{
	@Inject
	private JagexAuthClient authClient;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private EventBus events;

	private ScheduledExecutorService executor;
	private volatile LookupRun activeRun;
	private JDialog dialog;
	private JagexCharacterLookupPanel panel;

	@Override
	protected void startUp()
	{
		if (dialog == null)
		{
			executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactoryBuilder()
				.setNameFormat("jagex-character-lookup-%d").setDaemon(true).build());
			panel = new JagexCharacterLookupPanel(this::startBatch);
			dialog = new JDialog(ClientUI.getFrame(), "Jagex Character Lookup", false);
			dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
			dialog.addWindowListener(new WindowAdapter()
			{
				@Override
				public void windowClosing(WindowEvent event)
				{
					Microbot.stopPlugin(JagexCharacterLookupPlugin.this);
				}
			});
			dialog.setContentPane(panel);
			dialog.pack();
			dialog.setMinimumSize(dialog.getSize());
			dialog.setLocationRelativeTo(dialog.getOwner());
		}
		dialog.setVisible(true);
		dialog.toFront();
	}

	private synchronized Runnable startBatch(List<JagexCharacterInput> entries,
		Consumer<JagexCharacterResult> updates, Runnable onFinished)
	{
		if (activeRun != null)
		{
			activeRun.cancelled.set(true);
		}
		LookupRun run = new LookupRun();
		activeRun = run;
		JagexCharacterBatch batch = new JagexCharacterBatch(client, clientThread, events, authClient, entries,
			() -> run.cancelled.get() || activeRun != run, ignored -> {},
			result ->
			{
				if (!run.cancelled.get() && activeRun == run)
				{
					updates.accept(result);
				}
			}, () -> finishRun(run, onFinished));
		try
		{
			// Runs share one executor, so cancellation cannot overlap a pending account lookup.
			run.task = executor.scheduleWithFixedDelay(batch, 0, 200, TimeUnit.MILLISECONDS);
		}
		catch (RuntimeException ex)
		{
			activeRun = null;
			throw ex;
		}
		return () -> run.cancelled.set(true);
	}

	private synchronized void finishRun(LookupRun run, Runnable onFinished)
	{
		run.task.cancel(false);
		if (activeRun == run)
		{
			activeRun = null;
		}
		onFinished.run();
	}

	@Override
	protected synchronized void shutDown()
	{
		if (activeRun != null)
		{
			activeRun.cancelled.set(true);
			activeRun = null;
		}
		if (panel != null)
		{
			panel.clear();
			if (dialog != null)
			{
				dialog.dispose();
			}
			panel = null;
			dialog = null;
		}
		if (executor != null)
		{
			executor.shutdownNow();
			executor = null;
		}
	}

	private static final class LookupRun
	{
		private final AtomicBoolean cancelled = new AtomicBoolean();
		private ScheduledFuture<?> task;
	}
}
