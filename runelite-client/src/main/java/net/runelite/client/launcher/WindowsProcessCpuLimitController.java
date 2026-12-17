package net.runelite.client.launcher;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.Structure.FieldOrder;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns one anonymous CPU-limited Job Object for the current JVM; it never opens another process. */
final class WindowsProcessCpuLimitController implements AutoCloseable
{
	static final int JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION = 15;
	static final int CPU_RATE_CONTROL_ENABLE = 0x1;
	static final int CPU_RATE_CONTROL_HARD_CAP = 0x4;
	static final int HARD_CAP_FLAGS = CPU_RATE_CONTROL_ENABLE | CPU_RATE_CONTROL_HARD_CAP;

	private final JobApi api;
	private final HANDLE job;
	private final int percent;
	private final boolean alreadyInJob;
	private final AtomicBoolean closed = new AtomicBoolean();

	private WindowsProcessCpuLimitController(JobApi api, HANDLE job, int percent, boolean alreadyInJob)
	{
		this.api = api;
		this.job = job;
		this.percent = percent;
		this.alreadyInJob = alreadyInJob;
	}

	static WindowsProcessCpuLimitController start(int percent)
	{
		validatePercent(percent);
		if (!Platform.isWindows())
		{
			throw new IllegalStateException("--cpu-limit currently requires Windows 8 or later");
		}
		// Loading kernel32 is deliberately deferred until the option is requested.
		return start(percent, NativeApi.INSTANCE);
	}

	/** Native calls are injectable so validation never needs to cap the test runner's JVM. */
	static WindowsProcessCpuLimitController start(int percent, JobApi api)
	{
		validatePercent(percent);
		Objects.requireNonNull(api);
		HANDLE process = api.GetCurrentProcess();
		IntByReference inJob = new IntByReference();
		requireSuccess(api.IsProcessInJob(process, null, inJob), api, "IsProcessInJob");

		// A null name creates a distinct job; null security attributes make the handle non-inheritable.
		HANDLE job = api.CreateJobObjectW(Pointer.NULL, null);
		if (job == null || job.getPointer() == null)
		{
			throw nativeFailure(api, "CreateJobObjectW");
		}

		try
		{
			CpuRateInformation requested = new CpuRateInformation();
			requested.controlFlags = HARD_CAP_FLAGS;
			requested.cpuRate = percent * 100;
			requested.write();
			requireSuccess(api.SetInformationJobObject(job, JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION,
				requested.getPointer(), requested.size()), api, "SetInformationJobObject");

			CpuRateInformation actual = new CpuRateInformation();
			requireSuccess(api.QueryInformationJobObject(job, JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION,
				actual.getPointer(), actual.size(), null), api, "QueryInformationJobObject");
			actual.read();
			if (actual.controlFlags != HARD_CAP_FLAGS || actual.cpuRate != requested.cpuRate)
			{
				throw new IllegalStateException("Windows did not retain the requested CPU hard cap");
			}

			// Joining a job cannot be undone. Verify its configuration before this final operation.
			WindowsProcessCpuLimitController controller = new WindowsProcessCpuLimitController(
				api, job, percent, inJob.getValue() != 0);
			requireSuccess(api.AssignProcessToJobObject(job, process), api, "AssignProcessToJobObject");
			return controller;
		}
		catch (RuntimeException | Error failure)
		{
			try
			{
				requireSuccess(api.CloseHandle(job), api, "CloseHandle");
			}
			catch (RuntimeException | Error cleanupFailure)
			{
				failure.addSuppressed(cleanupFailure);
			}
			throw failure;
		}
	}

	int getPercent()
	{
		return percent;
	}

	/** This is only a membership check, not a claim about an ancestor job's CPU rate or affinity. */
	boolean wasAlreadyInJob()
	{
		return alreadyInJob;
	}

	/** Releases only our owned handle. Job membership and its CPU limit persist until the process exits. */
	@Override
	public void close()
	{
		if (closed.compareAndSet(false, true))
		{
			requireSuccess(api.CloseHandle(job), api, "CloseHandle");
		}
	}

	private static void validatePercent(int percent)
	{
		if (percent < 1 || percent > 100)
		{
			throw new IllegalArgumentException("--cpu-limit must be an integer from 1 to 100");
		}
	}

	private static void requireSuccess(boolean success, JobApi api, String operation)
	{
		if (!success)
		{
			throw nativeFailure(api, operation);
		}
	}

	private static IllegalStateException nativeFailure(JobApi api, String operation)
	{
		// Capture the error before any cleanup calls can overwrite the thread's native last-error value.
		int code = api.GetLastError();
		return new IllegalStateException(operation + " failed for the process CPU limit (Windows error "
			+ Integer.toUnsignedString(code) + ")");
	}

	/** The CpuRate member occupies the same four-byte union storage as Weight/MinRate/MaxRate. */
	@FieldOrder({"controlFlags", "cpuRate"})
	public static final class CpuRateInformation extends Structure
	{
		public int controlFlags;
		public int cpuRate;
	}

	/** Only the APIs required for this process's own job; no priority, affinity, UI or kill limits. */
	public interface JobApi extends StdCallLibrary
	{
		HANDLE GetCurrentProcess();
		boolean IsProcessInJob(HANDLE process, HANDLE job, IntByReference result);
		HANDLE CreateJobObjectW(Pointer securityAttributes, WString name);
		boolean SetInformationJobObject(HANDLE job, int informationClass, Pointer information, int informationLength);
		boolean QueryInformationJobObject(HANDLE job, int informationClass, Pointer information,
			int informationLength, IntByReference returnLength);
		boolean AssignProcessToJobObject(HANDLE job, HANDLE process);
		boolean CloseHandle(HANDLE handle);
		int GetLastError();
	}

	private static final class NativeApi
	{
		private static final JobApi INSTANCE = Native.load("kernel32", JobApi.class);
	}
}
