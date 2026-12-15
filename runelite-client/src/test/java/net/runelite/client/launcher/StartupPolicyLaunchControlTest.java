package net.runelite.client.launcher;

import com.google.gson.Gson;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.name.Names;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Stream;
import net.runelite.client.account.AccountClient;
import net.runelite.client.account.SessionManager;
import net.runelite.client.eventbus.EventBus;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

public class StartupPolicyLaunchControlTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void skipsOnlineInitializationOnlyInsideTheScopeAndCloseIsIdempotent() throws Exception
	{
		assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
		StartupPolicyLaunchControl scope = prepare();
		try
		{
			assertTrue(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
			String[] forwarded = scope.getForwardedArguments();
			assertEquals(1, Arrays.stream(forwarded).filter("--noupdate"::equals).count());
			forwarded[0] = "modified by caller";
			assertFalse(Arrays.asList(scope.getForwardedArguments()).contains("modified by caller"));
		}
		finally
		{
			scope.close();
			scope.close();
		}
		assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
	}

	@Test
	public void nestedScopesDoNotRestoreOnlineInitializationTooEarly() throws Exception
	{
		StartupPolicyLaunchControl first = prepare();
		try
		{
			try (StartupPolicyLaunchControl second = prepare())
			{
				assertTrue(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
				first.close();
				assertTrue("The remaining scope still owns the startup policy",
					StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
				first.close();
				assertTrue(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
			}
			assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
		}
		finally
		{
			first.close();
		}
	}

	@Test
	public void usesANewNonexistentSessionAndRemovesItsDirectoryAfterFailedStartup() throws Exception
	{
		Path session;
		try (StartupPolicyLaunchControl scope = prepare())
		{
			session = sessionFile(scope);
			assertTrue(session.isAbsolute());
			assertTrue(session.startsWith(temporary.getRoot().toPath().toAbsolutePath()));
			assertTrue(Files.isDirectory(session.getParent()));
			assertFalse("An empty file would produce a corrupt-session parse attempt", Files.exists(session));
		}
		assertFalse(Files.exists(session));
		assertFalse("Failed startup must not leave a private session directory", Files.exists(session.getParent()));
	}

	@Test
	public void successfulStartupKeepsTheSessionLocationAvailableAfterScopeClose() throws Exception
	{
		Path session;
		byte[] savedSession = "fixture-session-created-after-launch".getBytes(StandardCharsets.UTF_8);
		try (StartupPolicyLaunchControl scope = prepare())
		{
			session = sessionFile(scope);
			scope.keepSessionUntilExit();
		}
		assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
		assertTrue("The running session manager may save here after startup returns", Files.isDirectory(session.getParent()));
		Files.write(session, savedSession);
		assertArrayEquals(savedSession, Files.readAllBytes(session));
	}

	@Test
	public void concurrentScopesUseDifferentPrivateSessionPaths() throws Exception
	{
		try (StartupPolicyLaunchControl first = prepare(); StartupPolicyLaunchControl second = prepare())
		{
			assertNotEquals(sessionFile(first), sessionFile(second));
			assertNotEquals(sessionFile(first).getParent(), sessionFile(second).getParent());
		}
	}

	@Test
	public void replacesUserSessionArgumentFormsWithoutReadingOrModifyingTheUserFile() throws Exception
	{
		Path userSession = temporary.newFile("existing-session.json").toPath();
		byte[] original = "fixture user session retained verbatim".getBytes(StandardCharsets.UTF_8);
		Files.write(userSession, original);
		String[][] argumentForms = {
			{"--sessionfile", userSession.toString(), "--noupdate", "--debug"},
			{"-sessionfile", userSession.toString(), "-noupdate", "--debug"},
			{"--sessionfile=" + userSession, "--noupdate", "--debug"},
			{"-sessionfile=" + userSession, "-noupdate", "--debug"}
		};
		for (String[] arguments : argumentForms)
		{
			String[] originalArguments = arguments.clone();
			try (StartupPolicyLaunchControl scope = prepare(arguments))
			{
				String[] forwarded = scope.getForwardedArguments();
				assertTrue(Arrays.asList(forwarded).contains("--debug"));
				assertEquals(1, Arrays.stream(forwarded).filter("--noupdate"::equals).count());
				assertEquals(1, Arrays.stream(forwarded).filter(value -> value.startsWith("--sessionfile=")).count());
				assertFalse(Arrays.stream(forwarded).anyMatch(value -> value.contains(userSession.toString())));
				assertNotEquals(userSession.toAbsolutePath(), sessionFile(scope));
			}
			assertArrayEquals(originalArguments, arguments);
			assertArrayEquals(original, Files.readAllBytes(userSession));
		}
	}

	@Test
	public void keepsRecognizedOptionValuesEvenWhenTheyLookLikeStartupPolicyOptions() throws Exception
	{
		String[][] argumentForms = {
			{"--character", "--sessionfile"},
			{"-character", "-sessionfile"},
			{"--profile", "--noupdate"},
			{"-profile", "-noupdate"},
			{"--jav_config", "--sessionfile"},
			{"-jav_config", "--noupdate"},
			{"--proxy", "-sessionfile"},
			{"-proxy", "-noupdate"},
			{"--profile=--sessionfile"},
			{"-character=--noupdate"}
		};
		for (String[] arguments : argumentForms)
		{
			try (StartupPolicyLaunchControl scope = prepare(arguments))
			{
				String[] forwarded = scope.getForwardedArguments();
				int originalStart = -1;
				for (int i = 0; i + arguments.length <= forwarded.length; i++)
				{
					if (Arrays.equals(arguments, Arrays.copyOfRange(forwarded, i, i + arguments.length)))
					{
						originalStart = i;
						break;
					}
				}
				assertTrue("An option's value must not be consumed as another option", originalStart >= 0);
				assertFalse(Files.exists(sessionFile(scope)));
			}
		}
	}

	@Test
	public void normalizesRepeatedPolicyOptionsToOneForcedPair() throws Exception
	{
		try (StartupPolicyLaunchControl scope = prepare(
			"--sessionfile=first-file", "-sessionfile", "second-file", "--noupdate", "-noupdate", "--debug"))
		{
			String[] forwarded = scope.getForwardedArguments();
			assertEquals(1, Arrays.stream(forwarded).filter("--noupdate"::equals).count());
			assertEquals(1, Arrays.stream(forwarded).filter(value -> value.startsWith("--sessionfile=")).count());
			assertFalse(Arrays.asList(forwarded).contains("first-file"));
			assertFalse(Arrays.asList(forwarded).contains("second-file"));
			assertTrue(Arrays.asList(forwarded).contains("--debug"));
		}
	}

	@Test
	public void preservesEverythingAfterTheArgumentTerminatorAndInsertsPolicyBeforeIt() throws Exception
	{
		String[] arguments = {"--debug", "--", "--sessionfile", "literal-session-name", "-noupdate=false"};
		try (StartupPolicyLaunchControl scope = prepare(arguments))
		{
			String[] forwarded = scope.getForwardedArguments();
			int terminator = Arrays.asList(forwarded).indexOf("--");
			assertTrue(terminator > 0);
			assertArrayEquals(new String[]{"--sessionfile", "literal-session-name", "-noupdate=false"},
				Arrays.copyOfRange(forwarded, terminator + 1, forwarded.length));
			List<String> options = Arrays.asList(Arrays.copyOf(forwarded, terminator));
			assertTrue(options.contains("--debug"));
			assertTrue(options.contains("--noupdate"));
			assertTrue(options.stream().anyMatch(value -> value.startsWith("--sessionfile=")));
		}
	}

	@Test
	public void requiredValueEqualToTerminatorDoesNotSplitTheForcedPolicyArguments() throws Exception
	{
		String[] arguments = {"--character", "--", "--profile", "example"};
		try (StartupPolicyLaunchControl scope = prepare(arguments))
		{
			String[] forwarded = scope.getForwardedArguments();
			assertEquals("--noupdate", forwarded[0]);
			assertTrue(forwarded[1].startsWith("--sessionfile="));
			assertArrayEquals(arguments, Arrays.copyOfRange(forwarded, 2, forwarded.length));
		}
	}

	@Test
	public void realSessionManagerSkipsAccountValidationWhenThePrivateSessionDoesNotExist() throws Exception
	{
		AccountClient accountClient = mock(AccountClient.class);
		ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
		try (StartupPolicyLaunchControl scope = prepare())
		{
			Path session = sessionFile(scope);
			SessionManager manager = Guice.createInjector(new AbstractModule()
			{
				@Override
				protected void configure()
				{
					bind(File.class).annotatedWith(Names.named("sessionfile")).toInstance(session.toFile());
					bind(EventBus.class).toInstance(new EventBus());
					bind(AccountClient.class).toInstance(accountClient);
					bind(Gson.class).toInstance(new Gson());
					bind(String.class).annotatedWith(Names.named("runelite.oauth.redirect"))
						.toInstance("http://localhost/unused-test-redirect");
					bind(ScheduledExecutorService.class).toInstance(executor);
				}
			}).getInstance(SessionManager.class);

			manager.loadSession();

			assertNull(manager.getAccountSession());
			assertFalse(Files.exists(session));
			verifyNoInteractions(accountClient, executor);
		}
	}

	@Test
	public void invalidPolicyArgumentsDoNotLeaveAnActiveScopeOrTemporaryDirectory() throws Exception
	{
		String[][] arguments = {
			{"--sessionfile"}, {"-sessionfile"}, {"--sessionfile", "--"},
			{"--sessionfile="}, {"-sessionfile="}, {"--sessionfile", ""},
			{"--noupdate=true"}, {"-noupdate=false"}
		};
		for (String[] candidate : arguments)
		{
			try (StartupPolicyLaunchControl ignored = prepare(candidate))
			{
				fail("Invalid startup policy arguments must be rejected");
			}
			catch (IllegalArgumentException expected)
			{
				// The diagnostic must not depend on the user's original session contents.
			}
			assertFalse(StartupPolicyLaunchControl.shouldSkipOnlineInitialization());
			try (Stream<Path> children = Files.list(temporary.getRoot().toPath()))
			{
				assertEquals("Rejected arguments must not leak temporary directories", 0, children.count());
			}
		}
	}

	private StartupPolicyLaunchControl prepare(String... arguments) throws Exception
	{
		return StartupPolicyLaunchControl.prepare(arguments, temporary.getRoot().toPath());
	}

	private static Path sessionFile(StartupPolicyLaunchControl scope)
	{
		String value = Arrays.stream(scope.getForwardedArguments())
			.filter(argument -> argument.startsWith("--sessionfile="))
			.map(argument -> argument.substring("--sessionfile=".length()))
			.findFirst().orElse(null);
		assertNotNull("The policy must provide a private RuneLite session path", value);
		return Path.of(value);
	}
}
