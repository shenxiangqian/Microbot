package com.dsbot.accounts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AccountsAgentForkTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void packagedAgentHasPrivateAsmAndNoApplicationDependencies() throws Exception
	{
		try (JarFile jar = new JarFile(System.getProperty("accounts.agentJar")))
		{
			assertEquals("com.dsbot.accounts.AccountsAgent", jar.getManifest().getMainAttributes().getValue("Premain-Class"));
			assertEquals("false", jar.getManifest().getMainAttributes().getValue("Can-Retransform-Classes"));
			assertEquals("false", jar.getManifest().getMainAttributes().getValue("Can-Redefine-Classes"));
			assertNotNull(jar.getEntry("com/dsbot/accounts/internal/asm/ClassReader.class"));
			assertNotNull(jar.getEntry("META-INF/THIRD-PARTY-NOTICES.txt"));
			assertFalse(jar.stream().anyMatch(entry -> entry.getName().startsWith("org/objectweb/asm/")
				|| entry.getName().startsWith("net/runelite/") || entry.getName().startsWith("org/slf4j/")));
		}
	}

	@Test
	public void realPremainPassesVmVerificationAndPreparesStorageAfterMigration() throws Exception
	{
		assertTrue(run("enabled", true, false).contains("SUCCESS_enabled"));
	}

	@Test
	public void attachedAgentWithoutAPlanPreservesOriginalHome() throws Exception
	{
		assertTrue(run("disabled", true, false).contains("SUCCESS_disabled"));
	}

	@Test
	public void bridgeOnClasspathWithoutPremainCannotEnableIsolation() throws Exception
	{
		assertTrue(run("missing", false, false).contains("EXPECTED_MISSING"));
	}

	@Test
	public void unsupportedBytecodeStopsBeforeClassInitializationOrStorage() throws Exception
	{
		assertTrue(run("mismatch", true, false).contains("EXPECTED_MISMATCH"));
	}

	@Test
	public void targetLoadedByAnEarlierAgentCannotPassReadiness() throws Exception
	{
		assertTrue(run("early", true, true).contains("EXPECTED_MISMATCH"));
	}

	@Test
	public void storageFailureDoesNotInitializeTheGameOrChangeTheHomeProperty() throws Exception
	{
		assertTrue(run("storageFailure", true, false).contains("EXPECTED_STORAGE_FAILURE"));
	}

	private String run(String mode, boolean attach, boolean early) throws Exception
	{
		Path directory = temporary.newFolder(mode).toPath();
		Path fixtures = directory.resolve("fixtures");
		Files.createDirectories(fixtures);
		compileFixture(fixtures, "mismatch".equals(mode));
		Path agent = Path.of(System.getProperty("accounts.agentJar"));
		String testClasses = System.getProperty("accounts.testClasses");
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		command.add("-Xverify:all");
		command.add("-Dfixture.shared=" + directory.resolve("shared"));
		if (early)
		{
			Manifest manifest = new Manifest();
			manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
			manifest.getMainAttributes().putValue("Premain-Class", EarlyLoadAgent.class.getName());
			Path earlyAgent = directory.resolve("early-agent.jar");
			try (JarOutputStream ignored = new JarOutputStream(Files.newOutputStream(earlyAgent), manifest))
			{
				// The fixture entry point itself is already on the test class path.
			}
			command.add("-javaagent:" + earlyAgent);
		}
		if (attach)
		{
			command.add("-javaagent:" + agent);
		}
		command.add("-cp");
		command.add(fixtures + File.pathSeparator + testClasses + File.pathSeparator + agent);
		command.add(AgentForkMain.class.getName());
		command.add(mode);
		command.add(directory.resolve("accounts").toString());
		Path output = directory.resolve("fork-output.txt");
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
		if (!process.waitFor(30, TimeUnit.SECONDS))
		{
			process.destroyForcibly();
			throw new AssertionError("Agent test process did not finish within 30 seconds");
		}
		String result = Files.readString(output);
		assertEquals(result, 0, process.exitValue());
		return result;
	}

	private static void compileFixture(Path output, boolean mismatch) throws IOException
	{
		Path client = output.resolve("net/runelite/api/Client.java");
		Path runeLite = output.resolve("net/runelite/client/RuneLite.java");
		Files.createDirectories(client.getParent());
		Files.createDirectories(runeLite.getParent());
		Files.writeString(client, "package net.runelite.api; public interface Client { void initialize(); }", StandardCharsets.UTF_8);
		String source = String.join("\n",
			"package net.runelite.client;",
			"import java.io.File; import java.nio.file.*; import net.runelite.api.Client;",
			"public class RuneLite {",
			" public static final File RUNELITE_DIR = new File(System.getProperty(\"fixture.shared\"));",
			" static { System.setProperty(\"fixture.clinit\", \"true\"); }",
			" private final Client client = () -> System.setProperty(\"fixture.initializedHome\", System.getProperty(\"jagex.userhome\"));",
			" public void start() throws Exception {",
			"  copyJagexCache();",
			"  System.setProperty(\"jagex.disableBouncyCastle\", \"true\");",
			"  System.setProperty(\"" + (mismatch ? "changed.home" : "jagex.userhome") + "\", RUNELITE_DIR.getAbsolutePath());",
			"  client.initialize();",
			" }",
			" private static void copyJagexCache() throws Exception {",
			"  Path target = RUNELITE_DIR.toPath().resolve(\"jagexcache/oldschool/LIVE/main_file_cache.dat2\");",
			"  Files.createDirectories(target.getParent()); Files.writeString(target, \"migrated\");",
			" }",
			"}");
		Files.writeString(runeLite, source, StandardCharsets.UTF_8);
		JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
		assertNotNull("A JDK is required for agent fixture tests", compiler);
		assertEquals(0, compiler.run(null, null, null, "--release", "11", "-d", output.toString(), client.toString(), runeLite.toString()));
	}
}
