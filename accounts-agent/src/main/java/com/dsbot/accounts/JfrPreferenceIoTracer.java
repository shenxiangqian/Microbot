package com.dsbot.accounts;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/** Java 11 JFR snapshots observe Java I/O events without modifying file APIs or game classes. */
final class JfrPreferenceIoTracer implements PreferenceIoTracer.Session
{
	private static final Pattern PREFERENCES = Pattern.compile("preferences[0-9]*\\.dat");
	private static final Pattern JAGEX_PREFERENCES = Pattern.compile("jagex_[a-zA-Z0-9_-]+_preferences[0-9]*(?:_rc|_wip)?\\.dat");
	private final Path accountHome;
	private final Path sharedHome;
	private final Consumer<String> output;
	private final Path snapshotDirectory;
	private final Recording recording;
	private final ScheduledExecutorService worker;
	private final Thread shutdownHook;
	private Map<String, Integer> seen = new HashMap<>();
	private boolean closed;
	private boolean failed;

	private JfrPreferenceIoTracer(Path accountHome, Path sharedHome, Consumer<String> output, Recording recording)
		throws IOException
	{
		this.accountHome = accountHome.toAbsolutePath().normalize();
		this.sharedHome = sharedHome.toAbsolutePath().normalize();
		this.output = Objects.requireNonNull(output);
		this.recording = recording;
		snapshotDirectory = Files.createTempDirectory("accounts-preferences-io-");
		try
		{
			try
			{
				Files.setPosixFilePermissions(snapshotDirectory, EnumSet.of(PosixFilePermission.OWNER_READ,
					PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
			}
			catch (UnsupportedOperationException ignored)
			{
				// Windows inherits the current user's temporary-directory ACL.
			}
		}
		catch (IOException | RuntimeException failure)
		{
			Files.deleteIfExists(snapshotDirectory);
			throw failure;
		}
		worker = Executors.newSingleThreadScheduledExecutor(task ->
		{
			Thread thread = new Thread(task, "accounts-preferences-io");
			thread.setDaemon(true);
			return thread;
		});
		shutdownHook = new Thread(this::close, "accounts-preferences-io-close");
	}

	static JfrPreferenceIoTracer open(Path accountHome, Path sharedHome) throws IOException
	{
		return open(accountHome, sharedHome, ClientWarningLog::warn);
	}

	static JfrPreferenceIoTracer open(Path accountHome, Path sharedHome, Consumer<String> output) throws IOException
	{
		if (!FlightRecorder.isAvailable())
		{
			throw new IllegalStateException("JFR is unavailable");
		}
		Recording recording = new Recording();
		JfrPreferenceIoTracer tracer = null;
		try
		{
			recording.setName("accounts-preferences-io");
			recording.setToDisk(true);
			recording.setMaxAge(Duration.ofSeconds(30));
			recording.setMaxSize(8L * 1024 * 1024);
			recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
			recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();
			tracer = new JfrPreferenceIoTracer(accountHome, sharedHome, output, recording);
			recording.start();
			Runtime.getRuntime().addShutdownHook(tracer.shutdownHook);
			tracer.worker.scheduleWithFixedDelay(tracer::flushNow, 1, 1, TimeUnit.SECONDS);
			return tracer;
		}
		catch (IOException | RuntimeException | LinkageError failure)
		{
			if (tracer != null)
			{
				tracer.close();
			}
			else
			{
				recording.close();
			}
			throw failure;
		}
	}

	@Override
	public synchronized void flushNow()
	{
		if (!closed && !failed)
		{
			try
			{
				drain();
			}
			catch (IOException | RuntimeException failure)
			{
				failed = true;
				output.accept("ACCOUNTS_PREFERENCES_TRACE_FAILED: Diagnostics stopped ("
					+ failure.getClass().getSimpleName() + "); account storage remains enabled.");
				close();
			}
		}
		ClientWarningLog.flushPending();
	}

	private void drain() throws IOException
	{
		Path snapshot = Files.createTempFile(snapshotDirectory, "snapshot-", ".jfr");
		try
		{
			recording.dump(snapshot);
			Map<String, Integer> occurrences = new HashMap<>();
			try (RecordingFile events = new RecordingFile(snapshot))
			{
				while (events.hasMoreEvents())
				{
					RecordedEvent event = events.readEvent();
					String type = event.getEventType().getName();
					if (!("jdk.FileRead".equals(type) || "jdk.FileWrite".equals(type)))
					{
						continue;
					}
					String path = event.getString("path");
					String redacted = redactedPreferencePath(path);
					if (redacted == null)
					{
						continue;
					}
					boolean read = "jdk.FileRead".equals(type);
					long bytes = event.getLong(read ? "bytesRead" : "bytesWritten");
					boolean eof = read && event.getBoolean("endOfFile");
					RecordedThread thread = event.getThread();
					long threadId = thread == null ? -1 : thread.getJavaThreadId();
					String identity = event.getStartTime() + "|" + event.getDuration() + "|" + type
						+ "|" + path + "|" + bytes + "|" + eof + "|" + threadId;
					int count = occurrences.merge(identity, 1, Integer::sum);
					if (count > seen.getOrDefault(identity, 0))
					{
						output.accept(event.getStartTime() + " " + (read ? "READ" : "WRITE")
							+ " path=" + redacted + " bytes=" + bytes + (read ? " eof=" + eof : "")
							+ " outcome=UNAVAILABLE threadId=" + threadId);
					}
				}
			}
			// Counts retain identical events, while expiring entries with the bounded recording.
			seen = occurrences;
		}
		finally
		{
			Files.deleteIfExists(snapshot);
		}
	}

	String redactedPreferencePath(String raw)
	{
		if (raw == null)
		{
			return null;
		}
		try
		{
			Path path = Path.of(raw).toAbsolutePath().normalize();
			String name = path.getFileName().toString();
			if (!(PREFERENCES.matcher(name).matches() || JAGEX_PREFERENCES.matcher(name).matches()))
			{
				return null;
			}
			String scope = path.startsWith(accountHome) ? "ACCOUNT_HOME"
				: path.startsWith(sharedHome) ? "SHARED_HOME" : "OTHER";
			if ("OTHER".equals(scope))
			{
				return scope + "/" + name;
			}
			Path relative = ("ACCOUNT_HOME".equals(scope) ? accountHome : sharedHome).relativize(path);
			if (relative.getNameCount() == 1)
			{
				return scope + "/" + name;
			}
			Path knownCache = Path.of("jagexcache", "oldschool", "LIVE");
			if (knownCache.equals(relative.getParent()))
			{
				return scope + "/jagexcache/oldschool/LIVE/" + name;
			}
			return scope + "/<nested>/" + name;
		}
		catch (RuntimeException failure)
		{
			return null;
		}
	}

	@Override
	public synchronized void close()
	{
		if (closed)
		{
			return;
		}
		worker.shutdown();
		try
		{
			if (recording.getState() == jdk.jfr.RecordingState.RUNNING)
			{
				recording.stop();
			}
			if (!failed && recording.getState() == jdk.jfr.RecordingState.STOPPED)
			{
				drain();
			}
			else if (!failed && recording.getState() == jdk.jfr.RecordingState.CLOSED)
			{
				// JFR and application shutdown hooks run concurrently. JFR may close the
				// recording first; the last daemon interval cannot then be recovered.
				String message = "ACCOUNTS_PREFERENCES_TRACE_FINAL_FLUSH_UNAVAILABLE: JFR already closed; events since the last snapshot may be missing.";
				output.accept(message);
			}
		}
		catch (IOException | RuntimeException failure)
		{
			output.accept("ACCOUNTS_PREFERENCES_TRACE_CLOSE_FAILED: Final diagnostics could not be flushed.");
		}
		finally
		{
			closed = true;
			ClientWarningLog.flushPending();
			recording.close();
			try
			{
				Files.deleteIfExists(snapshotDirectory);
			}
			catch (IOException ignored)
			{
				// Diagnostic output cannot fail the client shutdown.
			}
			try
			{
				Runtime.getRuntime().removeShutdownHook(shutdownHook);
			}
			catch (IllegalStateException | SecurityException ignored)
			{
				// Already executing a VM shutdown hook.
			}
		}
	}
}
