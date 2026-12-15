package net.runelite.client.launcher;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid.IID;
import com.sun.jna.platform.win32.Guid.REFIID;
import com.sun.jna.ptr.PointerByReference;
import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.ProcessSession;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionCache;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionCreatedCallback;
import net.runelite.client.launcher.WindowsProcessAudioMuteController.SessionNotification;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Uses fake sessions and a local callback vtable; never initializes Core Audio or changes the system mixer. */
public class WindowsProcessAudioMuteControllerTest
{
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
