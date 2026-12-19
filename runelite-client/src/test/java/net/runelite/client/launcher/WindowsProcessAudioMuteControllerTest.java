package net.runelite.client.launcher;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid.IID;
import com.sun.jna.platform.win32.Guid.REFIID;
import com.sun.jna.platform.win32.WinNT.HRESULT;
import com.sun.jna.ptr.PointerByReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.AudioException;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.ProcessSession;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionCache;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionCreatedCallback;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionNotification;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Uses fake sessions and a local callback vtable; never initializes Core Audio or changes the system mixer. */
public class WindowsProcessAudioMuteControllerTest
{
	@Test
	public void missingEndpointReleasesStartupAndBacksOffUntilRecovery() throws Exception
	{
		CountDownLatch retryAllowed = new CountDownLatch(1);
		CountDownLatch recovered = new CountDownLatch(1);
		AtomicInteger attempts = new AtomicInteger();
		List<Long> delays = new ArrayList<>();
		Logger logger = (Logger) LoggerFactory.getLogger(WindowsProcessAudioMuteController.class);
		ListAppender<ILoggingEvent> events = new ListAppender<>();
		events.start();
		logger.addAppender(events);
		try (WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController())
		{
			controller.startWorker(ready ->
			{
				if (attempts.incrementAndGet() <= 5)
				{
					throw new AudioException("Default endpoint unavailable", new HRESULT(0x80070490));
				}
				ready.run();
				recovered.countDown();
			}, seconds ->
			{
				delays.add(seconds);
				retryAllowed.await();
			}, 5000);
			assertEquals(1, attempts.get());
			retryAllowed.countDown();
			assertTrue(recovered.await(5, TimeUnit.SECONDS));
			assertEquals(List.of(5L, 15L, 30L, 60L, 60L), delays);
			assertEquals(2, events.list.size());
			assertEquals(Level.WARN, events.list.get(0).getLevel());
			assertTrue(events.list.get(0).getFormattedMessage().contains("HRESULT=0x80070490"));
			assertNull(events.list.get(0).getThrowableProxy());
			assertEquals(Level.INFO, events.list.get(1).getLevel());
		}
		finally
		{
			logger.detachAppender(events);
			events.stop();
		}
	}

	@Test
	public void startupTimeoutKeepsTheSameAttemptAlive() throws Exception
	{
		CountDownLatch completeInitialization = new CountDownLatch(1);
		CountDownLatch muted = new CountDownLatch(1);
		AtomicInteger attempts = new AtomicInteger();
		try (WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController())
		{
			controller.startWorker(ready ->
			{
				attempts.incrementAndGet();
				await(completeInitialization);
				ready.run();
				muted.countDown();
			}, TimeUnit.SECONDS::sleep, 0);
			completeInitialization.countDown();
			assertTrue(muted.await(5, TimeUnit.SECONDS));
			assertEquals(1, attempts.get());
		}
	}

	@Test
	public void delayedEndpointFailureReportsOneWarningWithItsErrorCode() throws Exception
	{
		CountDownLatch failFirstAttempt = new CountDownLatch(1);
		CountDownLatch recovered = new CountDownLatch(1);
		AtomicInteger attempts = new AtomicInteger();
		Logger logger = (Logger) LoggerFactory.getLogger(WindowsProcessAudioMuteController.class);
		ListAppender<ILoggingEvent> events = new ListAppender<>();
		events.start();
		logger.addAppender(events);
		try (WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController())
		{
			controller.startWorker(ready ->
			{
				if (attempts.incrementAndGet() == 1)
				{
					await(failFirstAttempt);
					throw new AudioException("Default endpoint unavailable", new HRESULT(0x80070490));
				}
				ready.run();
				recovered.countDown();
			}, seconds -> { }, 0);
			failFirstAttempt.countDown();
			assertTrue(recovered.await(5, TimeUnit.SECONDS));
			assertEquals(1, events.list.stream().filter(event -> event.getLevel() == Level.WARN).count());
			assertTrue(events.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
				&& event.getFormattedMessage().contains("HRESULT=0x80070490")));
		}
		finally
		{
			logger.detachAppender(events);
			events.stop();
		}
	}

	@Test
	public void recoveryResetsTheDelayAndCloseInterruptsTheNextRetry() throws Exception
	{
		CountDownLatch waiting = new CountDownLatch(1);
		CountDownLatch interrupted = new CountDownLatch(1);
		List<Long> delays = new ArrayList<>();
		AtomicInteger attempts = new AtomicInteger();
		try (WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController())
		{
			controller.startWorker(ready ->
			{
				if (attempts.incrementAndGet() == 3)
				{
					ready.run();
				}
				throw new AudioException("Audio service unavailable", new HRESULT(0x88890010));
			}, seconds ->
			{
				delays.add(seconds);
				if (delays.size() == 3)
				{
					waiting.countDown();
					try
					{
						new CountDownLatch(1).await();
					}
					finally
					{
						interrupted.countDown();
					}
				}
			}, 5000);
			assertTrue(waiting.await(5, TimeUnit.SECONDS));
		}
		assertTrue(interrupted.await(1, TimeUnit.SECONDS));
		assertEquals(List.of(5L, 15L, 5L), delays);
		assertEquals(3, attempts.get());
	}

	@Test
	public void nativeAccessAndLinkageFailuresStopWithoutRetrying()
	{
		for (Error failure : List.of(new Error("Invalid memory access"), new UnsatisfiedLinkError("JNA unavailable")))
		{
			AtomicInteger attempts = new AtomicInteger();
			AtomicInteger retries = new AtomicInteger();
			try (WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController())
			{
				controller.startWorker(ready ->
				{
					attempts.incrementAndGet();
					throw failure;
				}, seconds -> retries.incrementAndGet(), 5000);
			}
			assertEquals(1, attempts.get());
			assertEquals(0, retries.get());
		}
	}

	@Test
	public void alreadyMutedSessionsAreNotWrittenAgainAndAnUnmuteIsCorrected()
	{
		FakeSession session = new FakeSession("process-session");
		try (SessionCache cache = new SessionCache())
		{
			cache.accept(session);
			assertTrue(session.muted);
			assertEquals(1, session.mutes);
			for (int i = 0; i < 20; i++)
			{
				cache.enforceMute();
			}
			assertEquals("Steady-state checks must not keep sending SetMute", 1, session.mutes);
			session.muted = false;
			cache.enforceMute();
			assertTrue(session.muted);
			assertEquals(2, session.mutes);
		}
		assertEquals(1, session.closes);
	}

	@Test
	public void notificationMutesBeforeReturningAndRequestsASafetyScan() throws Exception
	{
		FakeSession session = new FakeSession("new-process-session");
		try (SessionCache cache = new SessionCache())
		{
			SessionNotification notification = new SessionNotification(ignored -> session);
			assertEquals(0, callback(notification).invoke(Pointer.NULL, Pointer.createConstant(1)).intValue());
			assertTrue("New sessions must be muted in the callback, before the worker's next poll", session.muted);
			assertTrue(notification.takeRescanRequest());
			assertFalse(notification.takeRescanRequest());
			assertEquals(0, session.closes);
			notification.drainInto(cache);
			notification.stop();
			notification.releasePending();
		}
		assertEquals(1, session.closes);
	}

	@Test
	public void repeatedDiscoveryReleasesDuplicateHandlesAndRetainsTheOriginal()
	{
		FakeSession original = new FakeSession("same-instance-id");
		FakeSession duplicate = new FakeSession("same-instance-id");
		try (SessionCache cache = new SessionCache())
		{
			cache.accept(original);
			cache.accept(duplicate);
			assertEquals(1, duplicate.closes);
			assertEquals(0, duplicate.mutes);
			assertEquals(0, original.closes);
			cache.enforceMute();
			assertEquals(1, original.mutes);
		}
		assertEquals(1, original.closes);
		assertEquals(1, duplicate.closes);
	}

	@Test
	public void expiredAndDisconnectedSessionsReleaseResourcesAndAllowRediscovery()
	{
		FakeSession expired = new FakeSession("expired");
		FakeSession disconnected = new FakeSession("disconnected");
		FakeSession replacement = new FakeSession("disconnected");
		try (SessionCache cache = new SessionCache())
		{
			cache.accept(expired);
			cache.accept(disconnected);
			expired.expired = true;
			disconnected.failRead = true;
			cache.enforceMute();
			cache.enforceMute();
			assertEquals(1, expired.closes);
			assertEquals(1, disconnected.closes);
			cache.accept(replacement);
			assertTrue(replacement.muted);
		}
		assertEquals(1, replacement.closes);
	}

	@Test
	public void failedInitialMuteReleasesItsReferences()
	{
		FakeSession failed = new FakeSession("failed");
		failed.failMute = true;
		try (SessionCache cache = new SessionCache())
		{
			cache.accept(failed);
			cache.enforceMute();
			assertEquals(1, failed.closes);
		}
		assertEquals(1, failed.closes);
	}

	@Test
	public void closeIsIdempotentAndLateSessionsAreReleasedWithoutMuting()
	{
		FakeSession existing = new FakeSession("existing");
		FakeSession late = new FakeSession("late");
		SessionCache cache = new SessionCache();
		cache.accept(existing);
		cache.close();
		cache.close();
		cache.accept(late);
		cache.enforceMute();
		assertEquals(1, existing.closes);
		assertEquals(1, late.closes);
		assertEquals(0, late.mutes);
	}

	@Test
	public void stoppedNotificationCannotAcquireMoreSessionReferences() throws Exception
	{
		AtomicInteger reads = new AtomicInteger();
		try (SessionCache cache = new SessionCache())
		{
			SessionNotification notification = new SessionNotification(ignored ->
			{
				reads.incrementAndGet();
				return new FakeSession("unexpected");
			});
			notification.stop();
			assertEquals(0, callback(notification).invoke(Pointer.NULL, Pointer.createConstant(1)).intValue());
			assertEquals(0, reads.get());
			assertFalse(notification.takeRescanRequest());
		}
	}

	@Test
	public void callbackFailuresCannotEscapeThroughTheNativeBoundary() throws Exception
	{
		try (SessionCache cache = new SessionCache())
		{
			SessionNotification notification = new SessionNotification(ignored ->
			{
				throw new AssertionError("synthetic native callback failure");
			});
			assertTrue(callback(notification).invoke(Pointer.NULL, Pointer.createConstant(1)).intValue() < 0);
			assertTrue("The worker must retry session discovery after a callback failure",
				notification.takeRescanRequest());
			notification.stop();
		}
	}

	@Test
	public void localComVtableSupportsUnknownNotificationIdentityAndBalancedReferences()
	{
		// This exercises only our local JNA stdcall thunk. There is no Ole32 initialization or audio device access.
		assumeTrue(Platform.isWindows());
		try (SessionCache cache = new SessionCache())
		{
			SessionNotification notification = new SessionNotification(ignored -> null);
			try
			{
				Unknown local = new Unknown(notification.getPointer());
				PointerByReference identity = new PointerByReference();
				assertEquals(0, local.QueryInterface(new REFIID(new IID(
					"{00000000-0000-0000-C000-000000000046}")), identity).intValue());
				assertEquals(notification.getPointer(), identity.getValue());
				assertEquals(1, new Unknown(identity.getValue()).Release());
				assertEquals(0, local.QueryInterface(new REFIID(new IID(
					"{641DD20B-4D41-49CC-ABA3-174B9477BB08}")), identity).intValue());
				assertEquals(1, new Unknown(identity.getValue()).Release());
				assertTrue(local.QueryInterface(new REFIID(new IID(
					"{FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF}")), identity).intValue() < 0);
				assertEquals(Pointer.NULL, identity.getValue());
				assertEquals(2, local.AddRef());
				assertEquals(1, local.Release());
			}
			finally
			{
				notification.stop();
				assertEquals(0, notification.releaseReference());
			}
		}
	}

	@Test
	public void callbackReturnsWhileWorkerIsInsideACachedSessionCall() throws Exception
	{
		CountDownLatch workerEntered = new CountDownLatch(1);
		CountDownLatch finishWorker = new CountDownLatch(1);
		AtomicBoolean blockWorker = new AtomicBoolean();
		FakeSession cached = new FakeSession("cached")
		{
			@Override
			public boolean isMuted()
			{
				if (blockWorker.get())
				{
					workerEntered.countDown();
					await(finishWorker);
				}
				return super.isMuted();
			}
		};
		FakeSession created = new FakeSession("new-session");
		SessionCache cache = new SessionCache();
		SessionNotification notification = new SessionNotification(ignored -> created);
		SessionCreatedCallback callback = callback(notification);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try
		{
			cache.accept(cached);
			blockWorker.set(true);
			Future<?> worker = executor.submit(cache::enforceMute);
			assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
			Future<Integer> delivered = executor.submit(() ->
				callback.invoke(Pointer.NULL, Pointer.createConstant(1)).intValue());
			assertEquals("The native callback must not wait for the worker's cache monitor",
				Integer.valueOf(0), delivered.get(2, TimeUnit.SECONDS));
			assertTrue(created.muted);
			assertFalse(worker.isDone());
			finishWorker.countDown();
			worker.get(5, TimeUnit.SECONDS);
			notification.drainInto(cache);
		}
		finally
		{
			finishWorker.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
			notification.stop();
			notification.releasePending();
			cache.close();
		}
		assertEquals(1, cached.closes);
		assertEquals(1, created.closes);
	}

	@Test
	public void shutdownReleasesQueuedAndInFlightSessionsExactlyOnce() throws Exception
	{
		FakeSession queued = new FakeSession("queued");
		FakeSession late = new FakeSession("late-acquisition");
		CountDownLatch acquiring = new CountDownLatch(1);
		CountDownLatch finishAcquiring = new CountDownLatch(1);
		AtomicInteger sequence = new AtomicInteger();
		SessionNotification notification = new SessionNotification(ignored ->
		{
			if (sequence.getAndIncrement() == 0)
			{
				return queued;
			}
			acquiring.countDown();
			await(finishAcquiring);
			return late;
		});
		SessionCreatedCallback callback = callback(notification);
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try
		{
			callback.invoke(Pointer.NULL, Pointer.createConstant(1));
			Future<?> inFlight = executor.submit(() -> callback.invoke(Pointer.NULL, Pointer.createConstant(2)));
			assertTrue(acquiring.await(5, TimeUnit.SECONDS));
			notification.stop();
			notification.releasePending();
			assertEquals(1, queued.closes);
			finishAcquiring.countDown();
			inFlight.get(5, TimeUnit.SECONDS);
			notification.releasePending();
			assertEquals(1, queued.closes);
			assertEquals(1, late.closes);
			assertEquals(0, late.mutes);
		}
		finally
		{
			finishAcquiring.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
			notification.stop();
			notification.releasePending();
		}
	}

	@Test
	public void publicationThatRacesWithTheShutdownDrainIsReclaimed() throws Exception
	{
		FakeSession created = new FakeSession("publication-race");
		CountDownLatch publishing = new CountDownLatch(1);
		CountDownLatch finishPublishing = new CountDownLatch(1);
		ConcurrentLinkedQueue<ProcessSession> queue = new ConcurrentLinkedQueue<ProcessSession>()
		{
			@Override
			public boolean add(ProcessSession session)
			{
				publishing.countDown();
				await(finishPublishing);
				return super.add(session);
			}
		};
		SessionNotification notification = new SessionNotification(ignored -> created, queue);
		SessionCreatedCallback callback = callback(notification);
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try
		{
			Future<?> inFlight = executor.submit(() -> callback.invoke(Pointer.NULL, Pointer.createConstant(1)));
			assertTrue(publishing.await(5, TimeUnit.SECONDS));
			notification.stop();
			notification.releasePending();
			finishPublishing.countDown();
			inFlight.get(5, TimeUnit.SECONDS);
			notification.releasePending();
			assertEquals(1, created.closes);
			assertTrue(queue.isEmpty());
		}
		finally
		{
			finishPublishing.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
			notification.stop();
			notification.releasePending();
		}
	}

	@Test
	public void immediateMuteFailureReleasesTheAcquiredSessionAndRequestsRetry() throws Exception
	{
		FakeSession failed = new FakeSession("immediate-mute-failure");
		failed.failMute = true;
		SessionNotification notification = new SessionNotification(ignored -> failed);
		assertTrue(callback(notification).invoke(Pointer.NULL, Pointer.createConstant(1)).intValue() < 0);
		assertTrue(notification.takeRescanRequest());
		notification.stop();
		notification.releasePending();
		assertEquals(1, failed.closes);
	}

	private static void await(CountDownLatch latch)
	{
		try
		{
			if (!latch.await(5, TimeUnit.SECONDS))
			{
				throw new IllegalStateException("Timed out coordinating an offline callback test");
			}
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static SessionCreatedCallback callback(SessionNotification notification) throws Exception
	{
		Field field = SessionNotification.class.getDeclaredField("created");
		field.setAccessible(true);
		return (SessionCreatedCallback) field.get(notification);
	}

	private static class FakeSession implements ProcessSession
	{
		private final String id;
		private boolean muted;
		private boolean expired;
		private boolean failRead;
		private boolean failMute;
		private int mutes;
		private int closes;

		private FakeSession(String id)
		{
			this.id = id;
		}

		@Override
		public String id()
		{
			return id;
		}

		@Override
		public boolean isExpired()
		{
			return expired;
		}

		@Override
		public boolean isMuted()
		{
			if (failRead)
			{
				throw new IllegalStateException("Session disconnected");
			}
			return muted;
		}

		@Override
		public void mute()
		{
			if (failMute)
			{
				throw new IllegalStateException("Session disconnected");
			}
			mutes++;
			muted = true;
		}

		@Override
		public void close()
		{
			closes++;
		}
	}
}
