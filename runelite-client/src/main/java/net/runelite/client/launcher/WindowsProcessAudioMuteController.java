package net.runelite.client.launcher;

import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid.CLSID;
import com.sun.jna.platform.win32.Guid.IID;
import com.sun.jna.platform.win32.Guid.REFIID;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinDef.BOOL;
import com.sun.jna.platform.win32.WinNT.HRESULT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

@Slf4j
final class WindowsProcessAudioMuteController implements AutoCloseable
{
	private static final int COINIT_MULTITHREADED = 0;
	private static final int CLSCTX_INPROC_SERVER = 1;
	private static final int E_RENDER = 0;
	private static final int E_MULTIMEDIA = 1;
	private static final long START_TIMEOUT_SECONDS = 3L;
	private static final long SESSION_POLL_INTERVAL_MILLIS = 50L;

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

	private final AtomicBoolean running = new AtomicBoolean();
	private final CountDownLatch initialized = new CountDownLatch(1);
	private volatile Throwable initializationFailure;
	private Thread worker;

	private WindowsProcessAudioMuteController()
	{
	}

	static WindowsProcessAudioMuteController start()
	{
		if (!Platform.isWindows())
		{
			throw new IllegalStateException("--disable-sounds currently requires Windows");
		}

		WindowsProcessAudioMuteController controller = new WindowsProcessAudioMuteController();
		controller.startWorker();
		return controller;
	}

	private void startWorker()
	{
		running.set(true);
		worker = new Thread(this::run, "microbot-process-audio-mute");
		worker.setDaemon(true);
		worker.start();

		try
		{
			if (!initialized.await(START_TIMEOUT_SECONDS, TimeUnit.SECONDS))
			{
				close();
				throw new IllegalStateException("Timed out while enabling process audio mute");
			}
		}
		catch (InterruptedException ex)
		{
			close();
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while enabling process audio mute", ex);
		}

		if (initializationFailure != null)
		{
			close();
			throw new IllegalStateException("Unable to enable process audio mute", initializationFailure);
		}

		Runtime.getRuntime().addShutdownHook(
			new Thread(this::close, "microbot-process-audio-mute-shutdown"));
	}

	private void run()
	{
		boolean comInitialized = false;
		boolean startupCompleted = false;
		AudioSessionManager2 sessionManager = null;
		SimpleAudioVolume defaultVolume = null;

		try
		{
			HRESULT initializeResult = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, COINIT_MULTITHREADED);
			requireSuccess(initializeResult, "Unable to initialize Windows Core Audio");
			comInitialized = true;

			sessionManager = createSessionManager();
			defaultVolume = createAndMuteDefaultSession(sessionManager);

			startupCompleted = true;
			initialized.countDown();

			int processId = Kernel32.INSTANCE.GetCurrentProcessId();
			while (running.get())
			{
				muteProcessSessions(sessionManager, processId);
				sleepUntilNextPoll();
			}
		}
		catch (RuntimeException | LinkageError ex)
		{
			if (!startupCompleted)
			{
				initializationFailure = ex;
			}
			else if (running.get())
			{
				log.warn("Windows process audio mute stopped unexpectedly", ex);
			}
		}
		finally
		{
			initialized.countDown();
			release(defaultVolume);
			release(sessionManager);
			if (comInitialized)
			{
				Ole32.INSTANCE.CoUninitialize();
			}
		}
	}

	private static AudioSessionManager2 createSessionManager()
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
				release(device);
			}
		}
		finally
		{
			release(enumerator);
		}
	}

	private static SimpleAudioVolume createAndMuteDefaultSession(AudioSessionManager2 sessionManager)
	{
		PointerByReference volumeReference = new PointerByReference();
		requireSuccess(
			sessionManager.getSimpleAudioVolume(volumeReference),
			"Unable to create the process audio session");

		SimpleAudioVolume volume = new SimpleAudioVolume(volumeReference.getValue());
		try
		{
			requireSuccess(volume.setMute(true), "Unable to mute the process audio session");
			return volume;
		}
		catch (RuntimeException ex)
		{
			release(volume);
			throw ex;
		}
	}

	private static void muteProcessSessions(AudioSessionManager2 sessionManager, int processId)
	{
		PointerByReference sessionsReference = new PointerByReference();
		if (failed(sessionManager.getSessionEnumerator(sessionsReference)))
		{
			return;
		}

		AudioSessionEnumerator sessions = new AudioSessionEnumerator(sessionsReference.getValue());
		try
		{
			IntByReference countReference = new IntByReference();
			if (failed(sessions.getCount(countReference)))
			{
				return;
			}

			for (int index = 0; index < countReference.getValue(); index++)
			{
				muteProcessSession(sessions, index, processId);
			}
		}
		finally
		{
			release(sessions);
		}
	}

	private static void muteProcessSession(
		AudioSessionEnumerator sessions,
		int index,
		int processId)
	{
		PointerByReference controlReference = new PointerByReference();
		if (failed(sessions.getSession(index, controlReference)))
		{
			return;
		}

		Unknown control = new Unknown(controlReference.getValue());
		try
		{
			PointerByReference control2Reference = new PointerByReference();
			if (failed(control.QueryInterface(
				new REFIID(IID_IAUDIO_SESSION_CONTROL_2),
				control2Reference)))
			{
				return;
			}

			AudioSessionControl2 control2 =
				new AudioSessionControl2(control2Reference.getValue());
			try
			{
				IntByReference processIdReference = new IntByReference();
				if (failed(control2.getProcessId(processIdReference))
					|| processIdReference.getValue() != processId)
				{
					return;
				}

				muteSessionVolume(control);
			}
			finally
			{
				release(control2);
			}
		}
		finally
		{
			release(control);
		}
	}

	private static void muteSessionVolume(Unknown control)
	{
		PointerByReference volumeReference = new PointerByReference();
		if (failed(control.QueryInterface(new REFIID(IID_ISIMPLE_AUDIO_VOLUME), volumeReference)))
		{
			return;
		}

		SimpleAudioVolume volume = new SimpleAudioVolume(volumeReference.getValue());
		try
		{
			volume.setMute(true);
		}
		finally
		{
			release(volume);
		}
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
			throw new IllegalStateException(message);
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
	}
}
