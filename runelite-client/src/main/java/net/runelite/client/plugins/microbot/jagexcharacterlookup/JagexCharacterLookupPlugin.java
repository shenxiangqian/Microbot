package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.google.inject.Provides;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.rs.auth.JagexAuthClient;

@PluginDescriptor(
	name = PluginDescriptor.Default + "Jagex Character Lookup",
	description = "逐条测试账号列表，固定登录世界 361，成功退出后继续下一条",
	tags = {"microbot", "jagex", "session", "character", "test"},
	version = "1.2.1",
	enabledByDefault = false
)
public class JagexCharacterLookupPlugin extends Plugin
{
	@Inject
	private JagexCharacterLookupConfig config;

	@Inject
	private JagexAuthClient authClient;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private EventBus events;

	private volatile LookupRun activeRun;

	@Provides
	JagexCharacterLookupConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(JagexCharacterLookupConfig.class);
	}

	@Override
	protected synchronized void startUp()
	{
		shutDown();
		String input = config.sessionTokens();
		LookupRun run = new LookupRun();
		activeRun = run;
		JagexCharacterBatch batch = new JagexCharacterBatch(client, clientThread, events, authClient, input,
			() -> activeRun != run, message -> logForRun(run, message), run.executor::shutdown);
		run.task = run.executor.scheduleWithFixedDelay(batch, 0, 200, TimeUnit.MILLISECONDS);
	}

	@Override
	protected synchronized void shutDown()
	{
		LookupRun previous = activeRun;
		activeRun = null;
		if (previous != null)
		{
			previous.task.cancel(true);
			previous.executor.shutdownNow();
		}
	}

	private synchronized void logForRun(LookupRun run, String message)
	{
		if (activeRun == run && !Thread.currentThread().isInterrupted())
		{
			Microbot.log(message);
		}
	}

	private static final class LookupRun
	{
		private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(new ThreadFactoryBuilder()
			.setNameFormat("jagex-character-lookup-%d")
			.setDaemon(true)
			.build());
		private Future<?> task;
	}
}
