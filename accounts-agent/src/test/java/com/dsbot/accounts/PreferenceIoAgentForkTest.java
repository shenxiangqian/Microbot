package com.dsbot.accounts;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Verifies diagnostics through the packaged agent and the real startup helper, without a game. */
public class PreferenceIoAgentForkTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void logsPreferenceReadsAndWritesThroughThePackagedAgent() throws Exception
	{
		String log = run(true, false);
		assertTrue(log, log.contains("READ") && log.contains("WRITE"));
		assertTrue(log, log.contains("WARN|"));
		assertTrue(log, log.contains("ACCOUNT_HOME/preferences2.dat"));
		assertTrue(log, log.contains("SHARED_HOME/jagex_oldschool_preferences_rc.dat"));
		assertFalse(log.contains("PRIVATE!"));
		assertFalse(log.contains("private-account-identity"));
		assertFalse(log.contains("main_file_cache"));
	}

	@Test
	public void defaultStartupDoesNotCreateDiagnosticsLogs() throws Exception
	{
		assertFalse(run(false, false).contains("ACCOUNTS_PREFERENCES_TRACE_ENABLED"));
	}

	@Test
	public void missingJfrModuleKeepsTheOriginalPreferenceOperationsWorking() throws Exception
	{
		assertTrue(run(true, true).contains("WARN|ACCOUNTS_PREFERENCES_TRACE_UNAVAILABLE"));
	}

	private String run(boolean trace, boolean withoutJfr) throws Exception
	{
		Path directory = temporary.newFolder().toPath();
		Path fixture = directory.resolve("classes");
		Files.createDirectories(fixture.resolve("net/runelite/api"));
		Files.createDirectories(fixture.resolve("net/runelite/client"));
		Path client = fixture.resolve("net/runelite/api/Client.java");
		Path core = fixture.resolve("net/runelite/client/RuneLite.java");
		Files.writeString(client, "package net.runelite.api; public interface Client { void initialize(); }");
		Files.writeString(core, String.join("\n",
			"package net.runelite.client;",
			"import java.io.*; import java.nio.file.*; import net.runelite.api.Client;",
			"import ch.qos.logback.classic.*; import ch.qos.logback.classic.encoder.*; import ch.qos.logback.classic.spi.*; import ch.qos.logback.core.*;",
			"public class RuneLite {",
			" public static final File RUNELITE_DIR = new File(System.getProperty(\"fixture.shared\"));",
			" private static final net.runelite.client.ui.ConsoleLogAppender UI = new net.runelite.client.ui.ConsoleLogAppender();",
			" private final Client client = () -> { try { preferenceIo(); } catch(Exception e) { throw new RuntimeException(e); } };",
			" public void start() throws Exception { copyJagexCache();",
			"  System.setProperty(\"jagex.userhome\", RUNELITE_DIR.getAbsolutePath()); client.initialize(); }",
			" private static void copyJagexCache() throws Exception { Files.createDirectories(RUNELITE_DIR.toPath()); }",
			" private static void preferenceIo() throws Exception {",
			"  Path p=Path.of(System.getProperty(\"jagex.userhome\")).resolve(\"preferences2.dat\");",
			"  try(RandomAccessFile f=new RandomAccessFile(p.toFile(),\"rw\")) {",
			"   f.write(\"PRIVATE!\".getBytes(\"UTF-8\")); f.seek(0); f.readFully(new byte[8]); }",
			"  try(FileInputStream f=new FileInputStream(p.toFile())) { f.read(new byte[8]); }",
			"  try(RandomAccessFile f=new RandomAccessFile(new File(RUNELITE_DIR,\"jagex_oldschool_preferences_rc.dat\"),\"rw\")) { f.write(7); }",
			" }",
			" public static void main(String[] args) throws Exception {",
			"  LoggerContext ctx=(LoggerContext)org.slf4j.LoggerFactory.getILoggerFactory(); ctx.reset();",
			"  UI.setContext(ctx); UI.start(); ctx.getLogger(\"ROOT\").addAppender(UI);",
			"  PatternLayoutEncoder enc=new PatternLayoutEncoder(); enc.setContext(ctx); enc.setPattern(\"%level %msg%n\"); enc.start();",
			"  FileAppender<ILoggingEvent> disk=new FileAppender<>(); disk.setContext(ctx); disk.setFile(System.getProperty(\"fixture.diskLog\")); disk.setEncoder(enc); disk.start(); ctx.getLogger(\"ROOT\").addAppender(disk);",
			"  Class<?> b=Class.forName(\"com.dsbot.accounts.AgentBridge\");",
			"  b.getMethod(\"configure\",String.class,String.class,boolean.class).invoke(null,args[0],\"123\",false);",
			"  b.getMethod(\"requireReady\",Class.class).invoke(null,RuneLite.class);",
			"  new RuneLite().start(); awaitTrace(); System.out.println(\"PREFERENCE_OPERATIONS_OK\");",
			"  for(ILoggingEvent e:UI.events()) System.out.println(e.getLevel()+\"|\"+e.getFormattedMessage());",
			"  disk.stop();",
			" }",
			" private static void awaitTrace() throws Exception {",
			"  if(!Boolean.getBoolean(\"accounts.preferences.trace\") || !ModuleLayer.boot().findModule(\"jdk.jfr\").isPresent()) return;",
			"  long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);",
			"  synchronized(UI) { while(System.nanoTime()<deadline) {",
			"   boolean read=false,write=false; for(ILoggingEvent e:UI.events()) {",
			"    read |= e.getFormattedMessage().contains(\"READ path=\");",
			"    write |= e.getFormattedMessage().contains(\"WRITE path=SHARED_HOME/\");",
			"   } if(read && write) return; UI.wait(500);",
			"  }} throw new AssertionError(\"The asynchronous console trace did not arrive\");",
			" }",
			"}"));
		assertNotNull(ToolProvider.getSystemJavaCompiler());
		assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
			"--release", "11", "-cp", System.getProperty("accounts.loggingClasspath")
				+ File.pathSeparator + System.getProperty("accounts.testClasses"),
			"-d", fixture.toString(), client.toString(), core.toString()));
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		command.add("-Xverify:all");
		if (withoutJfr)
		{
			command.add("--limit-modules=java.base,java.instrument,java.xml,java.logging,java.management,java.naming");
		}
		command.add("-Dfixture.shared=" + directory.resolve("shared"));
		command.add("-Dfixture.diskLog=" + directory.resolve("ordinary-client.log"));
		command.add("-Daccounts.preferences.trace=" + trace);
		command.add("-javaagent:" + System.getProperty("accounts.agentJar"));
		command.add("-cp");
		command.add(fixture + File.pathSeparator + System.getProperty("accounts.agentJar")
			+ File.pathSeparator + System.getProperty("accounts.testClasses")
			+ File.pathSeparator + System.getProperty("accounts.loggingClasspath"));
		command.add("net.runelite.client.RuneLite");
		Path root = directory.resolve("private-account-identity");
		command.add(root.toString());
		Path output = directory.resolve("process-output.txt");
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
		if (!process.waitFor(40, TimeUnit.SECONDS))
		{
			process.destroyForcibly();
			throw new AssertionError("Preference logging fixture did not finish");
		}
		String text = Files.readString(output);
		assertEquals(text, 0, process.exitValue());
		assertTrue(text, text.contains("PREFERENCE_OPERATIONS_OK"));
		if (withoutJfr)
		{
			assertTrue(text, text.contains("ACCOUNTS_PREFERENCES_TRACE_UNAVAILABLE"));
		}
		else if (trace)
		{
			assertTrue(text, text.contains("ACCOUNTS_PREFERENCES_TRACE_ENABLED"));
		}
		assertFalse(Files.exists(root.resolve("123/.runelite/logs")));
		assertEquals("", Files.readString(directory.resolve("ordinary-client.log")));
		return text;
	}
}
