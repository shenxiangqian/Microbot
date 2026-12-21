package com.dsbot.accounts;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PreferenceIoTracerTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void disabledControllerDoesNotCreateLogsOrRecordingFiles() throws Exception
	{
		String previous = System.getProperty("accounts.preferences.trace");
		try
		{
			System.clearProperty("accounts.preferences.trace");
			Path account = temporary.newFolder("account-disabled").toPath();
			PreferenceIoTracer.start(account, temporary.newFolder("public-disabled").toPath());
			PreferenceIoTracer.flushNow();
			PreferenceIoTracer.close();
			assertFalse(Files.exists(account.resolve("logs")));
		}
		finally
		{
			restoreProperty(previous);
		}
	}

	@Test
	public void recordsCompletedRafAndStreamIoWithoutContentsOrPrivatePathsAndDoesNotDuplicateSnapshots() throws Exception
	{
		Path account = temporary.newFolder("account-private-character").toPath();
		Path shared = temporary.newFolder("public-private-username").toPath();
		Path outside = temporary.newFolder("other-private-path").toPath();
		Path preference = account.resolve("preferences.dat");
		Path publicPreference = shared.resolve("preferences2.dat");
		Path fallback = outside.resolve("jagex_oldschool_preferences2.dat");
		Files.writeString(preference, "PRIVATE_FILE_CONTENTS", StandardCharsets.UTF_8);
		List<String> messages = new CopyOnWriteArrayList<>();
		JfrPreferenceIoTracer tracer = JfrPreferenceIoTracer.open(account, shared, messages::add);
		try
		{
			try (RandomAccessFile file = new RandomAccessFile(preference.toFile(), "rw"))
			{
				byte[] bytes = new byte[4];
				assertEquals(4, file.read(bytes));
				file.seek(file.length());
				assertEquals(-1, file.read(bytes));
				file.seek(0);
				file.write(new byte[]{1, 2, 3});
			}
			Files.write(publicPreference, new byte[]{4, 5});
			Files.write(fallback, new byte[]{6});
			try (FileInputStream stream = new FileInputStream(publicPreference.toFile()))
			{
				assertEquals(4, stream.read());
			}
			Files.write(account.resolve("main_file_cache.dat2"), new byte[]{7, 8});
			Files.writeString(account.resolve("credentials.properties"), "DO_NOT_LOG_CREDENTIALS");
			tracer.flushNow();
			List<String> first = eventLines(messages);
			assertTrue(first.toString(), first.stream().anyMatch(line -> line.contains("READ path=ACCOUNT_HOME/preferences.dat bytes=4 eof=false")));
			assertTrue(first.toString(), first.stream().anyMatch(line -> line.contains("READ path=ACCOUNT_HOME/preferences.dat bytes=0 eof=true")));
			assertTrue(first.toString(), first.stream().anyMatch(line -> line.contains("WRITE path=ACCOUNT_HOME/preferences.dat bytes=3")));
			assertTrue(first.toString(), first.stream().anyMatch(line -> line.contains("READ path=SHARED_HOME/preferences2.dat")));
			assertTrue(first.toString(), first.stream().anyMatch(line -> line.contains("WRITE path=OTHER/jagex_oldschool_preferences2.dat")));
			tracer.flushNow();
			assertEquals(first, eventLines(messages));
			String log = String.join("\n", messages);
			assertFalse(log.contains("PRIVATE_FILE_CONTENTS"));
			assertFalse(log.contains("DO_NOT_LOG_CREDENTIALS"));
			assertFalse(log.contains("main_file_cache"));
			assertFalse(log.contains("credentials.properties"));
			assertFalse(log.contains("account-private-character"));
			assertFalse(log.contains("public-private-username"));
			assertFalse(log.contains("other-private-path"));
			assertTrue(first.stream().allMatch(line -> line.matches("^\\d{4}-.*Z (READ|WRITE) .* threadId=\\d+$")));
		}
		finally
		{
			tracer.close();
		}
		assertFalse(Files.exists(account.resolve("logs")));
	}

	@Test
	public void enabledControllerDoesNotCreateDedicatedTextLogFiles() throws Exception
	{
		String previous = System.getProperty("accounts.preferences.trace");
		Path account = temporary.newFolder("enabled-account").toPath();
		try
		{
			System.setProperty("accounts.preferences.trace", "true");
			PreferenceIoTracer.start(account, temporary.newFolder("enabled-public").toPath());
			Files.write(account.resolve("preferences2.dat"), new byte[]{1, 2, 3, 4, 5});
			PreferenceIoTracer.close();
			assertFalse(Files.exists(account.resolve("logs")));
			assertEquals(5, Files.size(account.resolve("preferences2.dat")));
		}
		finally
		{
			PreferenceIoTracer.close();
			restoreProperty(previous);
		}
	}

	@Test
	public void recognizesNumericAndBuildSuffixesWithoutLoggingUnrelatedNames() throws Exception
	{
		Path account = temporary.newFolder("account-names").toPath();
		List<String> messages = new CopyOnWriteArrayList<>();
		JfrPreferenceIoTracer tracer = JfrPreferenceIoTracer.open(account, temporary.newFolder("public-names").toPath(), messages::add);
		try
		{
			for (String name : new String[]{"preferences.dat", "preferences2.dat", "preferences123.dat",
				"jagex_oldschool_preferences.dat", "jagex_oldschool_preferences2_rc.dat",
				"jagex_oldschool_preferences2_wip.dat"})
			{
				assertEquals("ACCOUNT_HOME/" + name, tracer.redactedPreferencePath(account.resolve(name).toString()));
			}
			for (String name : new String[]{"preferences.json", "preferences2.dat.backup", "preferencesSecret.dat",
				"jagex_oldschool_preferences2_secret.dat", "main_file_cache.dat2", "random.dat"})
			{
				assertEquals(null, tracer.redactedPreferencePath(account.resolve(name).toString()));
			}
			assertEquals("ACCOUNT_HOME/jagexcache/oldschool/LIVE/preferences2.dat",
				tracer.redactedPreferencePath(account.resolve("jagexcache/oldschool/LIVE/preferences2.dat").toString()));
			assertEquals("ACCOUNT_HOME/<nested>/preferences2.dat",
				tracer.redactedPreferencePath(account.resolve("private-character/private-user/preferences2.dat").toString()));
			Path shared = temporary.getRoot().toPath().resolve("public-names");
			assertEquals("SHARED_HOME/jagexcache/oldschool/LIVE/preferences.dat",
				tracer.redactedPreferencePath(shared.resolve("jagexcache/oldschool/LIVE/preferences.dat").toString()));
			assertEquals("SHARED_HOME/<nested>/preferences.dat",
				tracer.redactedPreferencePath(shared.resolve("private-user/preferences.dat").toString()));
		}
		finally
		{
			tracer.close();
		}
	}

	@Test
	public void failedClosedFileIoDoesNotClaimASuccessfulOperation() throws Exception
	{
		Path account = temporary.newFolder("account-failed-io").toPath();
		Path preference = account.resolve("preferences.dat");
		Files.write(preference, new byte[]{1});
		List<String> messages = new CopyOnWriteArrayList<>();
		JfrPreferenceIoTracer tracer = JfrPreferenceIoTracer.open(account, temporary.newFolder("public-failed-io").toPath(), messages::add);
		try
		{
			RandomAccessFile closed = new RandomAccessFile(preference.toFile(), "rw");
			closed.close();
			try
			{
				closed.write(new byte[]{2});
				org.junit.Assert.fail("Writing a closed file must fail");
			}
			catch (IOException expected)
			{
				// JFR may still emit a zero-byte event from an instrumented finally block.
			}
			tracer.flushNow();
			List<String> lines = eventLines(messages);
			assertTrue(lines.toString(), lines.stream().anyMatch(line -> line.contains("WRITE path=ACCOUNT_HOME/preferences.dat bytes=0 outcome=UNAVAILABLE")));
			assertFalse(String.join("\n", messages).contains("success=true"));
		}
		finally
		{
			tracer.close();
		}
	}

	@Test
	public void sendsManyEventsToMemoryAndCleansPrivateSnapshotsOnClose() throws Exception
	{
		Path account = temporary.newFolder("account-memory").toPath();
		Set<Path> before = snapshotDirectories();
		List<String> messages = new CopyOnWriteArrayList<>();
		JfrPreferenceIoTracer tracer = JfrPreferenceIoTracer.open(account,
			temporary.newFolder("public-memory").toPath(), messages::add);
		Set<Path> created = snapshotDirectories();
		created.removeAll(before);
		assertEquals(1, created.size());
		try
		{
			try (RandomAccessFile file = new RandomAccessFile(account.resolve("preferences2.dat").toFile(), "rw"))
			{
				for (int i = 0; i < 2000; i++)
				{
					file.write(1);
				}
			}
			tracer.flushNow();
			assertEquals(2000, eventLines(messages).stream()
				.filter(line -> line.contains("WRITE path=ACCOUNT_HOME/preferences2.dat bytes=1")).count());
			List<String> first = eventLines(messages);
			tracer.flushNow();
			assertEquals(first, eventLines(messages));
			// The daemon can start its next temporary snapshot while this assertion runs.
			// Inspect between drains using the same monitor as flushNow().
			synchronized (tracer)
			{
				for (Path directory : created)
				{
					try (java.util.stream.Stream<Path> files = Files.list(directory))
					{
						assertEquals(0, files.count());
					}
				}
			}
		}
		finally
		{
			tracer.close();
		}
		assertFalse(Files.exists(account.resolve("logs")));
		for (Path directory : created)
		{
			assertFalse(Files.exists(directory));
		}
	}

	@Test
	public void reportsAnAlreadyClosedRecordingInsteadOfSilentlyClaimingFinalFlush() throws Exception
	{
		Path account = temporary.newFolder("account-closed-recording").toPath();
		List<String> messages = new CopyOnWriteArrayList<>();
		JfrPreferenceIoTracer tracer = JfrPreferenceIoTracer.open(account, temporary.newFolder("public-closed-recording").toPath(), messages::add);
		try
		{
			for (jdk.jfr.Recording recording : jdk.jfr.FlightRecorder.getFlightRecorder().getRecordings())
			{
				if ("accounts-preferences-io".equals(recording.getName()))
				{
					recording.close();
				}
			}
			tracer.close();
			assertTrue(String.join("\n", messages).contains("ACCOUNTS_PREFERENCES_TRACE_FINAL_FLUSH_UNAVAILABLE"));
			assertFalse(Files.exists(account.resolve("logs")));
		}
		finally
		{
			tracer.close();
		}
	}

	private static List<String> eventLines(List<String> messages)
	{
		return messages.stream().filter(line -> line.matches("^\\d{4}-.*Z (READ|WRITE) .*"))
			.collect(Collectors.toList());
	}

	private static Set<Path> snapshotDirectories() throws IOException
	{
		try (java.util.stream.Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir"))))
		{
			return files.filter(Files::isDirectory)
				.filter(file -> file.getFileName().toString().startsWith("accounts-preferences-io-"))
				.collect(Collectors.toSet());
		}
	}

	private static void restoreProperty(String previous)
	{
		if (previous == null)
		{
			System.clearProperty("accounts.preferences.trace");
		}
		else
		{
			System.setProperty("accounts.preferences.trace", previous);
		}
	}
}
