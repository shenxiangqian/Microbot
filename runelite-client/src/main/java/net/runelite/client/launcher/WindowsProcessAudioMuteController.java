package net.runelite.client.launcher;

import com.sun.jna.CallbackReference;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.COM.UnknownVTable;
import com.sun.jna.platform.win32.Guid.CLSID;
import com.sun.jna.platform.win32.Guid.IID;
import com.sun.jna.platform.win32.Guid.REFIID;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinDef.BOOL;
import com.sun.jna.platform.win32.WinNT.HRESULT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary.StdCallCallback;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;

@Slf4j
final class WindowsProcessAudioMuteController implements AutoCloseable
{
	private static final int COINIT_MULTITHREADED = 0;
	private static final int CLSCTX_INPROC_SERVER = 1;
	private static final int E_RENDER = 0;
	private static final int E_MULTIMEDIA = 1;
	private static final long START_TIMEOUT_MILLIS = 3000L;
	private static final long[] RETRY_DELAYS_SECONDS = {5, 15, 30, 60};
	private static final long SESSION_POLL_INTERVAL_MILLIS = 50L;
	private static final long SESSION_RESCAN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
	private static final long CLOSE_TIMEOUT_MILLIS = 1000L;

	private static final CLSID CLSID_MM_DEVICE_ENUMERATOR =
		new CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}");
	private static final IID IID_IMM_DEVICE_ENUMERATOR =
		new IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}");
	private static final IID IID_IAUDIO_SESSION_MANAGER_2 =
		new IID("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}");
	private static final IID IID_IAUDIO_SESSION_CONTROL_2 =
		new IID("{BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D}");
	private static final IID IID_ISIMPLE_AUDIO_VOLUME =
		new IID("{87CE5498-68D6-44E5-9215-6DA47EF883D8}");
	private static final IID IID_IUNKNOWN = new IID("{00000000-0000-0000-C000-000000000046}");
	private static final IID IID_IAUDIO_SESSION_NOTIFICATION =
		new IID("{641DD20B-4D41-49CC-ABA3-174B9477BB08}");

	private final AtomicBoolean running = new AtomicBoolean();
	private final CountDownLatch startupReleased = new CountDownLatch(1);
	private final CountDownLatch stopped = new CountDownLatch(1);
	private final NativeAudioFailure nativeFailure = new NativeAudioFailure();
	private int retryIndex;
	private Thread worker;

	static WindowsProcessAudioMuteController start()
	{
		if (!Platform.isWindows())
		{
			throw new IllegalStateException("--disable-sounds currently requires Windows");
		}

		WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController();
		controller.startWorker(controller::monitorSessions, TimeUnit.SECONDS::sleep, START_TIMEOUT_MILLIS);
		try
		{
			Runtime.getRuntime().addShutdownHook(
				new Thread(controller::close, "microbot-process-audio-mute-shutdown"));
		}
		catch (RuntimeException ex)
		{
			controller.close();
			throw ex;
		}
		return controller;
	}

	@FunctionalInterface
	interface AudioMonitor
	{
		void monitor(Runnable onReady);
	}

	@FunctionalInterface
	interface RetryDelay
	{
		void await(long seconds) throws InterruptedException;
	}

	void startWorker(AudioMonitor monitor, RetryDelay delay, long timeoutMillis)
	{
		running.set(true);
		worker = new Thread(() -> run(monitor, delay), "microbot-process-audio-mute");
		worker.setDaemon(true);
		worker.start();

		try
		{
			if (!startupReleased.await(timeoutMillis, TimeUnit.MILLISECONDS))
			{
				releaseAfterTimeout();
			}
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
		}
	}

	private synchronized void releaseAfterTimeout()
	{
		if (startupReleased.getCount() != 0)
		{
			log.info("Windows process audio mute is still initializing in the background. Audio may be audible.");
			startupReleased.countDown();
		}
	}

	private synchronized void muteReady()
	{
		if (startupReleased.getCount() == 0 && running.get())
		{
			log.info("Windows process audio mute is now active.");
		}
		retryIndex = 0;
		startupReleased.countDown();
	}

	private void run(AudioMonitor monitor, RetryDelay delay)
	{
		try
		{
			while (running.get() && !nativeFailure.hasFailed())
			{
				try
				{
					monitor.monitor(this::muteReady);
					return;
				}
				catch (AudioException ex)
				{
					// The previous attempt has released its COM references on this same worker.
					if (!running.get() || nativeFailure.hasFailed())
					{
						return;
					}
					if (retryIndex == 0)
					{
						startupReleased.countDown();
						log.warn("Windows process audio mute unavailable ({}). Retrying in the background.", ex.getMessage());
					}
					long seconds = RETRY_DELAYS_SECONDS[retryIndex];
					retryIndex = Math.min(retryIndex + 1, RETRY_DELAYS_SECONDS.length - 1);
					delay.await(seconds);
				}
			}
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
		}
		catch (RuntimeException | LinkageError failure)
		{
			if (running.get())
			{
				log.warn("Windows process audio mute stopped ({}).", failure.getClass().getSimpleName());
			}
		}
		catch (Error failure)
		{
			if (!nativeFailure.recordIfNativeFailure(failure))
			{
				throw failure;
			}
		}
		finally
		{
			running.set(false);
			startupReleased.countDown();
			stopped.countDown();
		}
	}

	private void monitorSessions(Runnable onReady)
	{
		boolean comInitialized = false;
		AudioSessionManager2 sessionManager = null;
		SimpleAudioVolume defaultVolume = null;
		SessionNotification notification = null;
		boolean notificationRegistered = false;
		SessionCache sessions = new SessionCache(nativeFailure);

		try
		{
			HRESULT initializeResult = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, COINIT_MULTITHREADED);
			requireSuccess(initializeResult, "Unable to initialize Windows Core Audio");
			comInitialized = true;

			sessionManager = createSessionManager(nativeFailure);
			nativeFailure.throwIfFailed();
			if (!running.get())
			{
				return;
			}
			defaultVolume = createAndMuteDefaultSession(sessionManager, nativeFailure);
			nativeFailure.throwIfFailed();
			int processId = Kernel32.INSTANCE.GetCurrentProcessId();
			notification = new SessionNotification(processId, nativeFailure);
			notificationRegistered = !failed(sessionManager.registerSessionNotification(notification.getPointer()));
			if (!notificationRegistered)
			{
				// Preserve the former discovery latency if this audio endpoint cannot deliver notifications.
				log.debug("Windows audio session notifications unavailable; using process session polling");
			}
			// GetCount also starts delivery of session notifications. Scan after registering to close the discovery race.
			cacheProcessSessions(sessionManager, processId, sessions, nativeFailure);
			nativeFailure.throwIfFailed();

			onReady.run();

			long nextRescan = System.nanoTime() + SESSION_RESCAN_INTERVAL_NANOS;
			while (running.get())
			{
				nativeFailure.throwIfFailed();
				notification.drainInto(sessions);
				long now = System.nanoTime();
				if (!notificationRegistered || notification.takeRescanRequest() || now - nextRescan >= 0)
				{
					cacheProcessSessions(sessionManager, processId, sessions, nativeFailure);
					nextRescan = now + SESSION_RESCAN_INTERVAL_NANOS;
				}
				// Most processes own just one or two sessions. Already-muted sessions perform no SetMute call.
				sessions.enforceMute();
				sleepUntilNextPoll();
			}
		}
		catch (Error failure)
		{
			// Stop native callbacks from acquiring sessions before we release the COM references.
			nativeFailure.recordIfNativeFailure(failure);
			throw failure;
		}
		finally
		{
			cleanupAudioResources(sessionManager, defaultVolume, notification, notificationRegistered,
				sessions, comInitialized);
		}
	}

	private void cleanupAudioResources(AudioSessionManager2 sessionManager, SimpleAudioVolume defaultVolume,
		SessionNotification notification, boolean notificationRegistered, SessionCache sessions, boolean comInitialized)
	{
		if (notification != null)
		{
			notification.stop();
			if (notificationRegistered)
			{
				nativeFailure.cleanup(() ->
				{
					if (failed(sessionManager.unregisterSessionNotification(notification.getPointer())))
					{
						log.debug("Windows audio notification cleanup deferred to the audio endpoint");
					}
				});
			}
			nativeFailure.cleanup(notification::releasePending);
			notification.releaseReference();
		}
		nativeFailure.cleanup(sessions::close);
		nativeFailure.cleanup(() -> release(defaultVolume));
		nativeFailure.cleanup(() -> release(sessionManager));
		if (comInitialized)
		{
			nativeFailure.cleanup(() -> Ole32.INSTANCE.CoUninitialize());
		}
	}

	private static AudioSessionManager2 createSessionManager(NativeAudioFailure nativeFailure)
	{
		PointerByReference enumeratorReference = new PointerByReference();
		HRESULT createResult = Ole32.INSTANCE.CoCreateInstance(
			CLSID_MM_DEVICE_ENUMERATOR,
			Pointer.NULL,
			CLSCTX_INPROC_SERVER,
			IID_IMM_DEVICE_ENUMERATOR,
			enumeratorReference);
		requireSuccess(createResult, "Unable to create the Windows audio device enumerator");

		MMDeviceEnumerator enumerator = new MMDeviceEnumerator(enumeratorReference.getValue());
		try
		{
			PointerByReference deviceReference = new PointerByReference();
			requireSuccess(
				enumerator.getDefaultAudioEndpoint(E_RENDER, E_MULTIMEDIA, deviceReference),
				"Unable to obtain the default Windows audio endpoint");

			MMDevice device = new MMDevice(deviceReference.getValue());
			try
			{
				PointerByReference managerReference = new PointerByReference();
				requireSuccess(
					device.activate(IID_IAUDIO_SESSION_MANAGER_2, managerReference),
					"Unable to activate the Windows audio session manager");
				return new AudioSessionManager2(managerReference.getValue());
			}
			finally
			{
				nativeFailure.cleanup(() -> release(device));
			}
		}
		finally
		{
			nativeFailure.cleanup(() -> release(enumerator));
		}
	}

	private static SimpleAudioVolume createAndMuteDefaultSession(AudioSessionManager2 sessionManager,
		NativeAudioFailure nativeFailure)
	{
		PointerByReference volumeReference = new PointerByReference();
		requireSuccess(
			sessionManager.getSimpleAudioVolume(volumeReference),
			"Unable to create the process audio session");

		SimpleAudioVolume volume = new SimpleAudioVolume(volumeReference.getValue());
		boolean retained = false;
		try
		{
			requireSuccess(volume.setMute(true), "Unable to mute the process audio session");
			retained = true;
			return volume;
		}
		finally
		{
			if (!retained)
			{
				nativeFailure.cleanup(() -> release(volume));
			}
		}
	}

	private static void cacheProcessSessions(AudioSessionManager2 sessionManager, int processId,
		SessionCache cache, NativeAudioFailure nativeFailure)
	{
		PointerByReference sessionsReference = new PointerByReference();
		requireSuccess(sessionManager.getSessionEnumerator(sessionsReference), "Unable to enumerate Windows audio sessions");

		AudioSessionEnumerator sessions = new AudioSessionEnumerator(sessionsReference.getValue());
		try
		{
			IntByReference countReference = new IntByReference();
			requireSuccess(sessions.getCount(countReference), "Unable to read the Windows audio session count");

			for (int index = 0; index < countReference.getValue(); index++)
			{
				nativeFailure.throwIfFailed();
				PointerByReference controlReference = new PointerByReference();
				if (!failed(sessions.getSession(index, controlReference)))
				{
					Unknown control = new Unknown(controlReference.getValue());
					try
					{
						cache.accept(readProcessSession(control, processId, nativeFailure));
					}
					finally
					{
						nativeFailure.cleanup(() -> release(control));
					}
				}
			}
		}
		finally
		{
			nativeFailure.cleanup(() -> release(sessions));
		}
	}

	/** The caller retains ownership of control; QueryInterface references are transferred to the returned session. */
	private static ProcessSession readProcessSession(Unknown control, int processId, NativeAudioFailure nativeFailure)
	{
		nativeFailure.throwIfFailed();
		PointerByReference control2Reference = new PointerByReference();
		if (failed(control.QueryInterface(new REFIID(IID_IAUDIO_SESSION_CONTROL_2), control2Reference)))
		{
			return null;
		}

		AudioSessionControl2 control2 = new AudioSessionControl2(control2Reference.getValue());
		SimpleAudioVolume volume = null;
		boolean retained = false;
		try
		{
			IntByReference processIdReference = new IntByReference();
			if (failed(control2.getProcessId(processIdReference)) || processIdReference.getValue() != processId)
			{
				return null;
			}

			PointerByReference idReference = new PointerByReference();
			String id;
			try
			{
				if (failed(control2.getSessionInstanceIdentifier(idReference)) || idReference.getValue() == null)
				{
					return null;
				}
				id = idReference.getValue().getWideString(0);
			}
			finally
			{
				if (idReference.getValue() != null)
				{
					nativeFailure.cleanup(() -> Ole32.INSTANCE.CoTaskMemFree(idReference.getValue()));
				}
			}
			nativeFailure.throwIfFailed();
			PointerByReference volumeReference = new PointerByReference();
			if (failed(control.QueryInterface(new REFIID(IID_ISIMPLE_AUDIO_VOLUME), volumeReference)))
			{
				return null;
			}
			volume = new SimpleAudioVolume(volumeReference.getValue());
			ProcessSession result = new NativeProcessSession(id, control2, volume, nativeFailure);
			retained = true;
			return result;
		}
		finally
		{
			if (!retained)
			{
				SimpleAudioVolume acquiredVolume = volume;
				nativeFailure.cleanup(() -> release(acquiredVolume));
				nativeFailure.cleanup(() -> release(control2));
			}
		}
	}

	/** Shared by the COM callback and worker so a native access failure ends all further audio work. */
	private static final class NativeAudioFailure
	{
		private final AtomicReference<Error> failure = new AtomicReference<>();

		boolean recordIfNativeFailure(Throwable cause)
		{
			if (cause.getClass() != Error.class || !"Invalid memory access".equals(cause.getMessage()))
			{
				return false;
			}
			if (failure.compareAndSet(null, (Error) cause))
			{
				log.warn("Windows process audio mute stopped after a native audio access failure; mute is no longer enforced.");
			}
			return true;
		}

		boolean hasFailed()
		{
			return failure.get() != null;
		}

		void throwIfFailed()
		{
			Error cause = failure.get();
			if (cause != null)
			{
				throw cause;
			}
		}

		void cleanup(Runnable action)
		{
			try
			{
				action.run();
			}
			catch (RuntimeException ex)
			{
				log.debug("Could not release a Windows audio resource ({})", ex.getClass().getSimpleName());
			}
			catch (Error cause)
			{
				if (!recordIfNativeFailure(cause))
				{
					throw cause;
				}
			}
		}
	}

	static final class AudioException extends IllegalStateException
	{
		AudioException(String message, HRESULT result)
		{
			super(result == null ? message : message + String.format(" HRESULT=0x%08X", result.intValue()));
		}
	}

	/** Small, native-independent cache; COM callbacks and the worker may both submit sessions. */
	static final class SessionCache implements AutoCloseable
	{
		private final Map<String, ProcessSession> sessions = new HashMap<>();
		private final NativeAudioFailure nativeFailure;
		private boolean closed;

		SessionCache()
		{
			this(new NativeAudioFailure());
		}

		private SessionCache(NativeAudioFailure nativeFailure)
		{
			this.nativeFailure = nativeFailure;
		}

		synchronized void accept(ProcessSession session)
		{
			if (session == null)
			{
				return;
			}
			boolean retained = false;
			try
			{
				nativeFailure.throwIfFailed();
				if (!closed && !sessions.containsKey(session.id()) && !session.isExpired())
				{
					ensureMuted(session);
					sessions.put(session.id(), session);
					retained = true;
				}
			}
			catch (RuntimeException ex)
			{
				// A new session can disconnect before we acquire it; the fallback scan can discover its replacement.
			}
			finally
			{
				if (!retained)
				{
					nativeFailure.cleanup(session::close);
				}
			}
		}

		synchronized void enforceMute()
		{
			Iterator<ProcessSession> iterator = sessions.values().iterator();
			while (iterator.hasNext())
			{
				nativeFailure.throwIfFailed();
				ProcessSession session = iterator.next();
				try
				{
					if (!session.isExpired())
					{
						ensureMuted(session);
						continue;
					}
				}
				catch (RuntimeException ex)
				{
					// Disconnected sessions may fail instead of reporting AudioSessionStateExpired.
				}
				iterator.remove();
				nativeFailure.cleanup(session::close);
			}
		}

		@Override
		public synchronized void close()
		{
			closed = true;
			for (ProcessSession session : sessions.values())
			{
				nativeFailure.cleanup(session::close);
			}
			sessions.clear();
		}

		private static void ensureMuted(ProcessSession session)
		{
			if (!session.isMuted())
			{
				session.mute();
			}
		}

	}

	interface ProcessSession extends AutoCloseable
	{
		String id();
		boolean isExpired();
		boolean isMuted();
		void mute();
		@Override
		void close();
	}

	private static final class NativeProcessSession implements ProcessSession
	{
		private final String id;
		private final AudioSessionControl2 control;
		private final SimpleAudioVolume volume;
		private final NativeAudioFailure nativeFailure;

		private NativeProcessSession(String id, AudioSessionControl2 control, SimpleAudioVolume volume,
			NativeAudioFailure nativeFailure)
		{
			this.id = id;
			this.control = control;
			this.volume = volume;
			this.nativeFailure = nativeFailure;
		}

		@Override
		public String id()
		{
			return id;
		}

		@Override
		public boolean isExpired()
		{
			nativeFailure.throwIfFailed();
			IntByReference state = new IntByReference();
			requireSuccess(control.getState(state), "Unable to read the process audio session state");
			return state.getValue() == 2;
		}

		@Override
		public boolean isMuted()
		{
			nativeFailure.throwIfFailed();
			IntByReference muted = new IntByReference();
			requireSuccess(volume.getMute(muted), "Unable to read process audio mute");
			return muted.getValue() != 0;
		}

		@Override
		public void mute()
		{
			nativeFailure.throwIfFailed();
			requireSuccess(volume.setMute(true), "Unable to mute the process audio session");
		}

		@Override
		public void close()
		{
			nativeFailure.cleanup(() -> release(volume));
			nativeFailure.cleanup(() -> release(control));
		}
	}

	/** IAudioSessionNotification: an IUnknown vtable followed by OnSessionCreated, all stdcall on Windows. */
	static final class SessionNotification
	{
		// Native COM references are invisible to the Java GC. Retain the Java callbacks until the last Release.
		private static final Set<SessionNotification> LIVE = ConcurrentHashMap.newKeySet();
		private final AtomicInteger references = new AtomicInteger(1);
		private final AtomicBoolean rescanRequested = new AtomicBoolean();
		private final ConcurrentLinkedQueue<ProcessSession> pending;
		private final Function<Pointer, ProcessSession> reader;
		private final NativeAudioFailure nativeFailure;
		private final AtomicBoolean accepting = new AtomicBoolean(true);
		private volatile Memory instance;
		private Memory vtable;
		private final UnknownVTable.QueryInterfaceCallback queryInterface = (self, iid, result) ->
		{
			try
			{
				if (result == null)
				{
					return new HRESULT(0x80004003); // E_POINTER
				}
				result.setValue(Pointer.NULL);
				if (iid != null && (IID_IUNKNOWN.equals(iid.getValue())
					|| IID_IAUDIO_SESSION_NOTIFICATION.equals(iid.getValue())))
				{
					// The native pointer is initialized before its vtable is exposed. Do not enter a Java monitor here.
					result.setValue(instance);
					references.incrementAndGet();
					return new HRESULT(0);
				}
				return new HRESULT(0x80004002); // E_NOINTERFACE
			}
			catch (Throwable failure)
			{
				recordCallbackFailure(failure);
				return new HRESULT(0x80004005); // E_FAIL; never propagate a Java failure into native code.
			}
		};
		private final UnknownVTable.AddRefCallback addRef = self -> references.incrementAndGet();
		private final UnknownVTable.ReleaseCallback release = self -> releaseReference();
		private final SessionCreatedCallback created = (self, control) ->
		{
			try
			{
				onSessionCreated(control);
				return new HRESULT(0);
			}
			catch (Throwable failure)
			{
				recordCallbackFailure(failure);
				return new HRESULT(0x80004005);
			}
		};

		SessionNotification(int processId)
		{
			this(processId, new NativeAudioFailure());
		}

		private SessionNotification(int processId, NativeAudioFailure nativeFailure)
		{
			this(control -> readProcessSession(new Unknown(control), processId, nativeFailure),
				new ConcurrentLinkedQueue<>(), nativeFailure);
		}

		SessionNotification(Function<Pointer, ProcessSession> reader)
		{
			this(reader, new ConcurrentLinkedQueue<>());
		}

		SessionNotification(Function<Pointer, ProcessSession> reader, ConcurrentLinkedQueue<ProcessSession> pending)
		{
			this(reader, pending, new NativeAudioFailure());
		}

		private SessionNotification(Function<Pointer, ProcessSession> reader,
			ConcurrentLinkedQueue<ProcessSession> pending, NativeAudioFailure nativeFailure)
		{
			this.reader = reader;
			this.pending = pending;
			this.nativeFailure = nativeFailure;
		}

		private void recordCallbackFailure(Throwable failure)
		{
			nativeFailure.recordIfNativeFailure(failure);
		}

		synchronized Pointer getPointer()
		{
			if (instance == null)
			{
				vtable = new Memory((long) Native.POINTER_SIZE * 4);
				vtable.setPointer(0, CallbackReference.getFunctionPointer(queryInterface));
				vtable.setPointer(Native.POINTER_SIZE, CallbackReference.getFunctionPointer(addRef));
				vtable.setPointer((long) Native.POINTER_SIZE * 2, CallbackReference.getFunctionPointer(release));
				vtable.setPointer((long) Native.POINTER_SIZE * 3, CallbackReference.getFunctionPointer(created));
				instance = new Memory(Native.POINTER_SIZE);
				instance.setPointer(0, vtable);
				LIVE.add(this);
			}
			return instance;
		}

		void onSessionCreated(Pointer control)
		{
			if (!accepting.get() || nativeFailure.hasFailed() || control == null)
			{
				return;
			}
			// Retry discovery within the normal 50ms cadence if acquisition or immediate muting fails.
			rescanRequested.set(true);
			// The callback's control is borrowed. reader retains only its own QueryInterface references.
			ProcessSession session = reader.apply(control);
			if (session == null)
			{
				return;
			}
			boolean transferred = false;
			try
			{
				if (!accepting.get() || nativeFailure.hasFailed())
				{
					return;
				}
				if (!session.isMuted())
				{
					session.mute();
				}
				if (accepting.get() && !nativeFailure.hasFailed())
				{
					// Never wait for the worker's cache lock: it can be inside a COM call that triggers this callback.
					pending.add(session);
					transferred = true;
					// Stop may have drained the queue just before this insertion. Reclaim only if we still own the item.
					if ((!accepting.get() || nativeFailure.hasFailed()) && pending.remove(session))
					{
						transferred = false;
					}
				}
			}
			finally
			{
				if (!transferred)
				{
					nativeFailure.cleanup(session::close);
				}
			}
		}

		void drainInto(SessionCache cache)
		{
			ProcessSession session;
			while ((session = pending.poll()) != null)
			{
				cache.accept(session);
			}
		}

		void releasePending()
		{
			ProcessSession session;
			while ((session = pending.poll()) != null)
			{
				ProcessSession pendingSession = session;
				nativeFailure.cleanup(pendingSession::close);
			}
		}

		boolean takeRescanRequest()
		{
			return rescanRequested.getAndSet(false);
		}

		void stop()
		{
			accepting.set(false);
		}

		int releaseReference()
		{
			int remaining = references.decrementAndGet();
			if (remaining == 0)
			{
				LIVE.remove(this);
			}
			return remaining;
		}
	}

	public interface SessionCreatedCallback extends StdCallCallback
	{
		HRESULT invoke(Pointer self, Pointer control);
	}

	private void sleepUntilNextPoll()
	{
		try
		{
			Thread.sleep(SESSION_POLL_INTERVAL_MILLIS);
		}
		catch (InterruptedException ex)
		{
			// close() interrupts the worker so the loop can observe running == false.
		}
	}

	@Override
	public void close()
	{
		running.set(false);
		Thread currentWorker = worker;
		if (currentWorker != null)
		{
			currentWorker.interrupt();
			if (currentWorker != Thread.currentThread())
			{
				try
				{
					stopped.await(CLOSE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
				}
				catch (InterruptedException ex)
				{
					Thread.currentThread().interrupt();
				}
			}
		}
	}

	private static boolean failed(HRESULT result)
	{
		return result == null || result.intValue() < 0;
	}

	private static void requireSuccess(HRESULT result, String message)
	{
		if (failed(result))
		{
			throw new AudioException(message, result);
		}
	}

	private static void release(Unknown value)
	{
		if (value != null)
		{
			value.Release();
		}
	}

	private static class MMDeviceEnumerator extends Unknown
	{
		MMDeviceEnumerator(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT getDefaultAudioEndpoint(
			int dataFlow,
			int role,
			PointerByReference deviceReference)
		{
			return (HRESULT) _invokeNativeObject(
				4,
				new Object[]{getPointer(), dataFlow, role, deviceReference},
				HRESULT.class);
		}
	}

	private static class MMDevice extends Unknown
	{
		MMDevice(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT activate(IID interfaceId, PointerByReference interfaceReference)
		{
			return (HRESULT) _invokeNativeObject(
				3,
				new Object[]{
					getPointer(),
					interfaceId,
					CLSCTX_INPROC_SERVER,
					Pointer.NULL,
					interfaceReference
				},
				HRESULT.class);
		}
	}

	private static class AudioSessionManager2 extends Unknown
	{
		AudioSessionManager2(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT getSimpleAudioVolume(PointerByReference volumeReference)
		{
			return (HRESULT) _invokeNativeObject(
				4,
				new Object[]{getPointer(), Pointer.NULL, 0, volumeReference},
				HRESULT.class);
		}

		HRESULT getSessionEnumerator(PointerByReference sessionsReference)
		{
			return (HRESULT) _invokeNativeObject(
				5,
				new Object[]{getPointer(), sessionsReference},
				HRESULT.class);
		}

		HRESULT registerSessionNotification(Pointer notification)
		{
			return (HRESULT) _invokeNativeObject(6,
				new Object[]{getPointer(), notification}, HRESULT.class);
		}

		HRESULT unregisterSessionNotification(Pointer notification)
		{
			return (HRESULT) _invokeNativeObject(7,
				new Object[]{getPointer(), notification}, HRESULT.class);
		}
	}

	private static class AudioSessionEnumerator extends Unknown
	{
		AudioSessionEnumerator(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT getCount(IntByReference countReference)
		{
			return (HRESULT) _invokeNativeObject(
				3,
				new Object[]{getPointer(), countReference},
				HRESULT.class);
		}

		HRESULT getSession(int index, PointerByReference controlReference)
		{
			return (HRESULT) _invokeNativeObject(
				4,
				new Object[]{getPointer(), index, controlReference},
				HRESULT.class);
		}
	}

	private static class AudioSessionControl2 extends Unknown
	{
		AudioSessionControl2(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT getProcessId(IntByReference processIdReference)
		{
			return (HRESULT) _invokeNativeObject(
				14,
				new Object[]{getPointer(), processIdReference},
				HRESULT.class);
		}

		HRESULT getState(IntByReference state)
		{
			return (HRESULT) _invokeNativeObject(3,
				new Object[]{getPointer(), state}, HRESULT.class);
		}

		HRESULT getSessionInstanceIdentifier(PointerByReference identifier)
		{
			return (HRESULT) _invokeNativeObject(13,
				new Object[]{getPointer(), identifier}, HRESULT.class);
		}
	}

	private static class SimpleAudioVolume extends Unknown
	{
		SimpleAudioVolume(Pointer pointer)
		{
			super(pointer);
		}

		HRESULT setMute(boolean muted)
		{
			return (HRESULT) _invokeNativeObject(
				5,
				new Object[]{getPointer(), new BOOL(muted), Pointer.NULL},
				HRESULT.class);
		}

		HRESULT getMute(IntByReference muted)
		{
			return (HRESULT) _invokeNativeObject(6,
				new Object[]{getPointer(), muted}, HRESULT.class);
		}
	}
}
