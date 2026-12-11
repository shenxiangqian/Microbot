package net.runelite.client.plugins.microbot;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.util.Global;
import net.runelite.client.plugins.microbot.agentserver.handler.ScriptHeartbeatRegistry;
import net.runelite.client.plugins.microbot.util.input.InputArbiter;
import net.runelite.client.plugins.microbot.util.input.InputLoop;
import net.runelite.client.plugins.microbot.util.player.Rs2Player;
import org.mockito.MockedStatic;
import org.slf4j.event.Level;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ScriptPauseControllerTest
{
	private static final class PauseAwareTestScript extends Script
	{
		void startLoop()
		{
			mainScheduledFuture = scheduledFuture = scheduledExecutorService.scheduleWithFixedDelay(() -> { }, 1, 1, TimeUnit.DAYS);
		}

		@Override
		protected boolean runsWhileLoggedOut()
		{
			return true;
		}
	}

	@PluginDescriptor(name = "<html>[<font color=green>D</font>] Pause Test Plugin")
	private static final class PauseAwareTestPlugin extends Plugin
	{
		private final PauseAwareTestScript script = new PauseAwareTestScript();
	}

	@PluginDescriptor(name = "<html>[<font color=green>D</font>] Multi Script Plugin")
	private static final class MultiScriptTestPlugin extends Plugin
	{
		private final PauseAwareTestScript first = new PauseAwareTestScript();
		private final PauseAwareTestScript second = new PauseAwareTestScript();
	}

	private ScriptScheduledExecutor executor;
	private Client client;
	private Object previousClient;
	private String previousStatus;

	@Before
	public void setUp() throws Exception
	{
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		previousStatus = Microbot.status;
		client = mock(Client.class);
		Field field = Microbot.class.getDeclaredField("client");
		field.setAccessible(true);
		previousClient = field.get(null);
		field.set(null, client);
		executor = new ScriptScheduledExecutor(2, task -> new Thread(task, "pause-test"));
		InputArbiter.resetForTest();
	}

	@After
	public void tearDown() throws Exception
	{
		executor.shutdownNow();
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		Microbot.status = previousStatus;
		assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
		Field field = Microbot.class.getDeclaredField("client");
		field.setAccessible(true);
		field.set(null, previousClient);
		InputArbiter.resetForTest();
	}

	@Test
	public void periodicTasksKeepStateAndResumeWithoutBeingCancelled() throws Exception
	{
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		AtomicInteger state = new AtomicInteger(7);
		CountDownLatch resumed = new CountDownLatch(1);
		Future<?> loop = executor.scheduleWithFixedDelay(() -> {
			state.incrementAndGet();
			resumed.countDown();
		}, 0, 10, TimeUnit.MILLISECONDS);
		assertFalse(resumed.await(100, TimeUnit.MILLISECONDS));
		assertEquals(7, state.get());
		assertFalse(loop.isDone());
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		assertTrue(resumed.await(2, TimeUnit.SECONDS));
		assertTrue(state.get() > 7);
		loop.cancel(true);
	}

	@Test
	public void fixedRateTaskDoesNotReplayMissedTicksAfterInFlightPause() throws Exception
	{
		CountDownLatch paused = new CountDownLatch(1);
		CountDownLatch nextTick = new CountDownLatch(1);
		AtomicInteger calls = new AtomicInteger();
		java.util.concurrent.atomic.AtomicLong resumedAt = new java.util.concurrent.atomic.AtomicLong();
		java.util.concurrent.atomic.AtomicLong nextAt = new java.util.concurrent.atomic.AtomicLong();
		Future<?> loop = executor.scheduleAtFixedRate(() -> {
			if (calls.incrementAndGet() == 1) {
				ScriptPauseController.setPaused(true);
				paused.countDown();
				ScriptPauseController.awaitResume();
				resumedAt.set(System.nanoTime());
			} else {
				nextAt.compareAndSet(0, System.nanoTime());
				nextTick.countDown();
			}
		}, 0, 100, TimeUnit.MILLISECONDS);
		assertTrue(paused.await(2, TimeUnit.SECONDS));
		assertFalse(nextTick.await(250, TimeUnit.MILLISECONDS));
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		assertTrue(nextTick.await(2, TimeUnit.SECONDS));
		assertTrue("Missed ticks replayed immediately", nextAt.get() - resumedAt.get() >= TimeUnit.MILLISECONDS.toNanos(90));
		loop.cancel(true);
	}

	@Test
	public void queuedOneShotWaitsForResumeAndKeepsItsResult() throws Exception
	{
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		Future<Integer> task = executor.schedule(() -> 42, 0, TimeUnit.MILLISECONDS);
		assertPending(task);
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		assertEquals(Integer.valueOf(42), task.get(2, TimeUnit.SECONDS));
	}

	@Test
	public void inFlightWaitPreservesStackAndDoesNotConsumeTimeoutDuringPause() throws Exception
	{
		CountDownLatch conditionChecked = new CountDownLatch(1);
		AtomicBoolean satisfied = new AtomicBoolean();
		Future<Integer> task = executor.submit(() -> {
			int localState = 42;
			boolean success = Global.sleepUntil(() -> {
				if (conditionChecked.getCount() > 0) {
					ScriptPauseController.setPaused(true);
					conditionChecked.countDown();
				}
				return satisfied.get();
			}, 250);
			return success ? localState : -1;
		});
		assertTrue(conditionChecked.await(2, TimeUnit.SECONDS));
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		long frozenTime = ScriptPauseController.activeTimeNanos();
		try {
			task.get(400, TimeUnit.MILLISECONDS);
			fail("Paused wait completed");
		} catch (TimeoutException expected) {
			assertEquals(frozenTime, ScriptPauseController.activeTimeNanos());
		}
		satisfied.set(true);
		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		assertEquals(Integer.valueOf(42), task.get(2, TimeUnit.SECONDS));
	}

	@Test
	public void waitNeverBlocksClientOrSwingThread() throws Exception
	{
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		when(client.isClientThread()).thenReturn(true);
		assertFalse(ScriptPauseController.awaitResume());
		when(client.isClientThread()).thenReturn(false);
		SwingUtilities.invokeAndWait(() -> assertFalse(ScriptPauseController.awaitResume()));
	}

	@Test
	public void sleepStillWaitsOnSwingThreadWhenItIsNotTheClientThread() throws Exception
	{
		when(client.isClientThread()).thenReturn(false);
		AtomicLong elapsedNanos = new AtomicLong();
		SwingUtilities.invokeAndWait(() -> {
			long start = System.nanoTime();
			Global.sleep(80);
			elapsedNanos.set(System.nanoTime() - start);
		});
		assertTrue("Swing-thread wait returned before the requested delay", elapsedNanos.get() >= TimeUnit.MILLISECONDS.toNanos(60));
	}

	@Test
	public void pauseRemainsIndependentOfLegacyPauseWriters() throws Exception
	{
		boolean original = Microbot.pauseAllScripts.get();
		try {
			ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
			Microbot.pauseAllScripts.set(false);
			assertTrue(ScriptPauseController.isPaused());
			Microbot.pauseAllScripts.set(true);
			ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
			assertTrue(Microbot.pauseAllScripts.get());
		} finally {
			Microbot.pauseAllScripts.set(original);
		}
	}

	@Test
	public void pauseRejectsNewAndInFlightGestures() throws Exception
	{
		AtomicBoolean ran = new AtomicBoolean();
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		assertEquals(InputLoop.Result.ABORTED, InputLoop.run(emit -> ran.set(true)));
		assertFalse(ran.get());

		ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch continueGesture = new CountDownLatch(1);
		java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
		try
		{
			Future<InputLoop.Result> gesture = worker.submit(() -> InputLoop.run(emit -> {
				entered.countDown();
				try
				{
					continueGesture.await();
				}
				catch (InterruptedException ex)
				{
					Thread.currentThread().interrupt();
				}
				emit.checkpoint();
			}));
			assertTrue(entered.await(2, TimeUnit.SECONDS));
			ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
			ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
			continueGesture.countDown();
			assertEquals(InputLoop.Result.ABORTED, gesture.get(2, TimeUnit.SECONDS));
		}
		finally
		{
			worker.shutdownNow();
			assertTrue(worker.awaitTermination(2, TimeUnit.SECONDS));
		}
	}

	@Test
	public void pausedWorkerCanBeInterruptedForPluginShutdown() throws Exception
	{
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		Future<?> task = executor.submit(() -> fail("Cancelled task ran"));
		assertPending(task);
		assertTrue(task.cancel(true));
		executor.shutdownNow();
		assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
	}

	@Test
	public void scriptStartedWhilePausedKeepsItsLoopAndReportsPausedWithoutLogging() throws Exception
	{
		PauseAwareTestScript script = new PauseAwareTestScript();
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			script.startLoop();
			assertFalse(script.run());
			assertFalse(script.run());
			assertTrue(script.isRunning());
			assertFalse(script.mainScheduledFuture.isDone());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);
			microbot.verify(() -> Microbot.log(anyString(), any(Level.class)), never());
			microbot.verify(Microbot::isLoggedIn, never());
		}
		finally
		{
			script.shutdown();
			script.scheduledExecutorService.shutdownNow();
		}
	}

	@Test
	public void scriptRestartedDuringSamePauseStaysQuietAndResumesItsGuard() throws Exception
	{
		String previousStatus = Microbot.status;
		PauseAwareTestScript script = new PauseAwareTestScript();
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS);
			 MockedStatic<Rs2Player> player = mockStatic(Rs2Player.class))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			microbot.when(Microbot::isLoggedIn).thenReturn(false);
			script.startLoop();
			assertFalse(script.run());
			assertTrue(script.isRunning());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);

			script.shutdown();
			Microbot.status = "IDLE";
			script.startLoop();
			assertFalse(script.run());
			assertFalse(script.run());
			assertTrue(script.isRunning());
			microbot.verify(() -> Microbot.log(anyString(), any(Level.class)), never());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);

			ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
			assertEquals("IDLE", Microbot.status);
			assertTrue("a script which supports logged-out work resumes after manual pause", script.run());
		}
		finally
		{
			Microbot.status = previousStatus;
			script.shutdown();
			script.scheduledExecutorService.shutdownNow();
		}
	}

	@Test
	public void scriptStartedWhilePausedDoesNotQueueChatOrReadGameState() throws Exception
	{
		String previousStatus = Microbot.status;
		PauseAwareTestScript script = new PauseAwareTestScript();
		ClientThread clientThread = mock(ClientThread.class);
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			microbot.when(Microbot::getClientThread).thenReturn(clientThread);
			microbot.when(Microbot::isLoggedIn).thenReturn(true);
			microbot.clearInvocations();
			clearInvocations(client, clientThread);
			script.startLoop();
			assertFalse(script.run());
			assertFalse(script.run());

			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);
			assertTrue(script.isRunning());
			verifyNoInteractions(clientThread);
			verify(client, never()).addChatMessage(any(ChatMessageType.class), anyString(), anyString(), anyString());
			microbot.verify(Microbot::isLoggedIn, never());
		}
		finally
		{
			Microbot.status = previousStatus;
			script.shutdown();
			script.scheduledExecutorService.shutdownNow();
		}
	}

	@Test
	public void ownedScriptPausesBeforeLookingUpPluginOrGameState() throws Exception
	{
		PauseAwareTestPlugin plugin = new PauseAwareTestPlugin();
		PluginManager pluginManager = mock(PluginManager.class);
		when(pluginManager.getPlugins()).thenReturn(java.util.Collections.singleton(plugin));
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			microbot.when(Microbot::getPluginManager).thenReturn(pluginManager);
			plugin.script.startLoop();
			assertFalse(plugin.script.run());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);
			assertTrue(plugin.script.isRunning());
			microbot.verify(Microbot::getPluginManager, never());
			microbot.verify(Microbot::isLoggedIn, never());
			microbot.verify(() -> Microbot.log(anyString(), any(Level.class)), never());
		}
		finally
		{
			plugin.script.shutdown();
			plugin.script.scheduledExecutorService.shutdownNow();
		}
	}

	@Test
	public void pluginWithSeveralScriptsRemainsPausedAcrossPauseCyclesWithoutLogging() throws Exception
	{
		MultiScriptTestPlugin plugin = new MultiScriptTestPlugin();
		PluginManager pluginManager = mock(PluginManager.class);
		when(pluginManager.getPlugins()).thenReturn(java.util.Collections.singleton(plugin));
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			microbot.when(Microbot::getPluginManager).thenReturn(pluginManager);

			plugin.first.startLoop();
			plugin.second.startLoop();
			assertFalse(plugin.first.run());
			assertFalse(plugin.second.run());
			assertTrue(plugin.first.isRunning());
			assertTrue(plugin.second.isRunning());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);

			ScriptPauseController.setPaused(false).get(2, TimeUnit.SECONDS);
			plugin.first.shutdown();
			plugin.second.shutdown();
			ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);

			plugin.first.startLoop();
			plugin.second.startLoop();
			assertFalse(plugin.first.run());
			assertFalse(plugin.second.run());
			assertTrue(plugin.first.isRunning());
			assertTrue(plugin.second.isRunning());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);
			microbot.verify(() -> Microbot.log(anyString(), any(Level.class)), never());
		}
		finally
		{
			plugin.first.shutdown();
			plugin.first.scheduledExecutorService.shutdownNow();
			plugin.second.shutdown();
			plugin.second.scheduledExecutorService.shutdownNow();
		}
	}

	@Test
	public void registryUnloadPreventsFurtherGameReadsAndHeartbeat() throws Exception
	{
		PauseAwareTestScript script = new PauseAwareTestScript();
		assertTrue(script.disposeForClassLoaderUnload(1000));
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class))
		{
			assertFalse(script.run());
			assertFalse(script.isRunning());
			assertNull(ScriptHeartbeatRegistry.getHealth(script.getClass().getName()));
			microbot.verifyNoInteractions();
		}
	}

	@Test
	public void anonymousScriptPausesWithoutLookingUpADisplayNameOrLogging() throws Exception
	{
		Script script = new Script() { };
		ScriptPauseController.setPaused(true).get(2, TimeUnit.SECONDS);
		try (MockedStatic<Microbot> microbot = mockStatic(Microbot.class, CALLS_REAL_METHODS))
		{
			microbot.when(Microbot::getEventBus).thenReturn(null);
			script.mainScheduledFuture = script.scheduledExecutorService.scheduleWithFixedDelay(() -> { }, 1, 1, TimeUnit.DAYS);
			assertFalse(script.run());
			assertTrue(script.isRunning());
			assertEquals(ScriptPauseController.PAUSED_STATUS, Microbot.status);
			microbot.verify(Microbot::getPluginManager, never());
			microbot.verify(Microbot::isLoggedIn, never());
			microbot.verify(() -> Microbot.log(anyString(), any(Level.class)), never());
		}
		finally
		{
			script.shutdown();
			script.scheduledExecutorService.shutdownNow();
		}
	}

	private static void assertPending(Future<?> task) throws Exception
	{
		try {
			task.get(100, TimeUnit.MILLISECONDS);
			fail("Task ran during manual pause");
		} catch (TimeoutException expected) {
			assertFalse(task.isDone());
		}
	}
}
