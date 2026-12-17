package net.runelite.client.launcher;

import java.util.function.Consumer;
import java.util.function.IntFunction;
import lombok.extern.slf4j.Slf4j;

/** Keeps this JVM's CPU job alive for the entire client lifetime. */
@Slf4j
public final class CpuLimitLaunchControl
{
	private static final Installation INSTALLATION = new Installation(
		WindowsProcessCpuLimitController::start,
		hook -> Runtime.getRuntime().addShutdownHook(hook));

	private CpuLimitLaunchControl()
	{
	}

	public static void apply(CpuLimitLaunchArguments arguments)
	{
		INSTALLATION.apply(arguments);
	}

	/** Separate state lets tests verify installation without restricting the test JVM or registering hooks. */
	static final class Installation
	{
		private final IntFunction<WindowsProcessCpuLimitController> starter;
		private final Consumer<Thread> shutdownHooks;
		private WindowsProcessCpuLimitController controller;

		Installation(IntFunction<WindowsProcessCpuLimitController> starter, Consumer<Thread> shutdownHooks)
		{
			this.starter = starter;
			this.shutdownHooks = shutdownHooks;
		}

		synchronized void apply(CpuLimitLaunchArguments arguments)
		{
			if (!arguments.hasCpuLimit())
			{
				return;
			}
			int percent = arguments.getCpuLimit();
			if (controller != null)
			{
				if (controller.getPercent() != percent)
				{
					throw new IllegalStateException("This JVM already has a different --cpu-limit; restart to change it.");
				}
				return;
			}

			WindowsProcessCpuLimitController started = starter.apply(percent);
			// Do not scope this to Bootstrap.start(): rendering, scripts, JIT and GC must remain limited afterwards.
			controller = started;
			try
			{
				shutdownHooks.accept(new Thread(started::close, "microbot-cpu-limit-shutdown"));
			}
			catch (RuntimeException failure)
			{
				// Windows cannot detach a live process from a job. Closing only releases our handle.
				try
				{
					started.close();
				}
				catch (RuntimeException cleanupFailure)
				{
					failure.addSuppressed(cleanupFailure);
				}
				throw new IllegalStateException("Unable to register CPU limit cleanup; client startup was stopped.", failure);
			}
			if (started.wasAlreadyInJob())
			{
				log.warn("CPU hard limit {}% applied inside an existing Windows job; any parent CPU quota also applies.", percent);
			}
			else
			{
				log.info("CPU hard limit {}% applied to this client process", percent);
			}
		}
	}
}
