package net.runelite.client;

import com.google.inject.AbstractModule;
import com.google.inject.Binding;
import com.google.inject.Key;
import com.google.inject.name.Names;
import com.google.inject.spi.Element;
import com.google.inject.spi.Elements;
import com.google.inject.spi.InstanceBinding;
import com.google.inject.spi.LinkedKeyBinding;
import com.google.inject.spi.ProviderInstanceBinding;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import joptsimple.OptionException;
import joptsimple.ValueConversionException;
import net.runelite.client.launcher.StartupPolicyLaunchControl;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import okhttp3.OkHttpClient;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;

public class MicrobotBootstrapTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void commandLineContractMatchesTheCoreEntryPoint() throws Exception
	{
		// Read the compiled upstream main without invoking it, opening the UI or touching config.
		Set<String> upstreamOptions = new HashSet<>();
		visitClass(RuneLite.class, new ClassVisitor(Opcodes.ASM9)
		{
			@Override
			public MethodVisitor visitMethod(int access, String name, String descriptor,
				String signature, String[] exceptions)
			{
				if (!"main".equals(name))
				{
					return null;
				}
				return new MethodVisitor(Opcodes.ASM9)
				{
					private final List<String> strings = new ArrayList<>();

					@Override
					public void visitLdcInsn(Object value)
					{
						if (value instanceof String)
						{
							strings.add((String) value);
						}
					}

					@Override
					public void visitMethodInsn(int opcode, String owner, String method,
						String methodDescriptor, boolean isInterface)
					{
						if ("joptsimple/OptionParser".equals(owner) && "accepts".equals(method))
						{
							assertTrue("Update the CLI contract for a changed accepts overload",
								methodDescriptor.startsWith("(Ljava/lang/String;Ljava/lang/String;"));
							upstreamOptions.add(strings.get(strings.size() - 2));
						}
					}
				};
			}
		});
		assertFalse("The upstream entry point must expose its option declarations", upstreamOptions.isEmpty());
		Set<String> bootstrapOptions = new HashSet<>(
			MicrobotBootstrap.parseArguments(new String[0]).parser.recognizedOptions().keySet());
		bootstrapOptions.remove("[arguments]");
		assertEquals("New upstream options must also be supported by the bootstrap", upstreamOptions, bootstrapOptions);
	}

	@Test
	public void parsesLegacySyntaxAndKeepsProxyCredentialsAsAnOpaqueArgument()
	{
		String proxy = "socks5://example-user:special%21%40%23@proxy.invalid:1080";
		MicrobotBootstrap.ParsedArguments parsed = MicrobotBootstrap.parseArguments(new String[]{
			"-developer-mode", "--debug", "-proxy=" + proxy, "--safe-mode",
			"--insecure-skip-tls-verification", "--insecure-write-credentials",
			"--disable-telemetry", "--disable-walker-update", "--noupdate",
			"--profile", "example-profile", "--character", "example-character",
			"--jav_config", "https://config.invalid/jav_config.ws"
		});
		assertEquals(proxy, parsed.options.valueOf(parsed.proxyInfo));
		assertTrue(parsed.options.has("developer-mode"));
		assertTrue(parsed.options.has("debug"));
		assertTrue(parsed.options.has("safe-mode"));
		assertTrue(parsed.options.has("insecure-skip-tls-verification"));
		assertTrue(parsed.options.has(parsed.insecureWriteCredentials));
		assertEquals("example-profile", parsed.options.valueOf("profile"));
		assertEquals("example-character", parsed.options.valueOf("character"));
		assertEquals("https://config.invalid/jav_config.ws", parsed.options.valueOf("jav_config"));
	}

	@Test
	public void defaultOptionsPreserveCoreDefaults()
	{
		MicrobotBootstrap.ParsedArguments parsed = MicrobotBootstrap.parseArguments(new String[0]);
		assertEquals(RuneLite.DEFAULT_SESSION_FILE, parsed.options.valueOf(parsed.sessionfile));
		assertEquals(RuneLiteProperties.getJavConfig(), parsed.options.valueOf("jav_config"));
		assertFalse(parsed.options.has("safe-mode"));
		assertFalse(parsed.options.has("insecure-skip-tls-verification"));
		assertFalse(parsed.options.has(parsed.insecureWriteCredentials));
	}

	@Test
	public void startupPolicyReachesCoreBindingsWithoutChangingProfileOrPositionalArguments() throws Exception
	{
		File previousSession = new File(temporary.getRoot(), "previous.session");
		try (StartupPolicyLaunchControl policy = StartupPolicyLaunchControl.prepare(new String[]{
			"--sessionfile", previousSession.getAbsolutePath(), "--profile", "local-profile",
			"--character=--sessionfile", "--", "--sessionfile", "positional-value"
		}))
		{
			MicrobotBootstrap.ParsedArguments parsed = MicrobotBootstrap.parseArguments(policy.getForwardedArguments());
			File session = parsed.options.valueOf(parsed.sessionfile);
			assertFalse(session.equals(previousSession));
			assertFalse(session.equals(RuneLite.DEFAULT_SESSION_FILE));
			assertTrue(session.getParentFile().isDirectory());
			assertFalse(session.exists());
			assertEquals("local-profile", parsed.options.valueOf("profile"));
			assertEquals("--sessionfile", parsed.options.valueOf("character"));
			assertEquals(List.of("--sessionfile", "positional-value"), parsed.options.nonOptionArguments());

			RuneLiteModule module = MicrobotBootstrap.createRuneLiteModule(parsed, mock(OkHttpClient.class),
				() -> null, mock(RuntimeConfigLoader.class), false, false);
			Map<Key<?>, Binding<?>> bindings = bindings(Elements.getElements(module));
			assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "noupdate"));
			assertEquals(session, namedValue(bindings, File.class, "sessionfile"));
			assertEquals("local-profile", namedValue(bindings, String.class, "profile"));
		}
	}

	@Test
	public void securityAndProfileOptionsReachTheUnmodifiedCoreModule() throws Exception
	{
		File session = new File(temporary.getRoot(), "selected.session");
		MicrobotBootstrap.ParsedArguments parsed = MicrobotBootstrap.parseArguments(new String[]{
			"--disable-telemetry", "--disable-walker-update", "--insecure-write-credentials",
			"--noupdate", "--profile", "selected-profile", "--character", "selected-character",
			"--sessionfile", session.getAbsolutePath()
		});
		RuntimeConfigLoader config = mock(RuntimeConfigLoader.class);
		List<Element> elements = Elements.getElements(MicrobotBootstrap.createRuneLiteModule(
			parsed, new OkHttpClient(), () -> { throw new AssertionError("Client must not be loaded"); },
			config, true, true));
		Map<Key<?>, Binding<?>> bindings = bindings(elements);
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "developerMode"));
		// Recovery can request safe mode without a command-line flag.
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "safeMode"));
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "disableTelemetry"));
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "disableWalkerUpdate"));
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "insecureWriteCredentials"));
		assertEquals(Boolean.TRUE, namedValue(bindings, Boolean.class, "noupdate"));
		assertEquals(session, namedValue(bindings, File.class, "sessionfile"));
		assertEquals("selected-profile", namedValue(bindings, String.class, "profile"));
		assertEquals("selected-character", namedValue(bindings, String.class, "character"));
	}

	@Test
	public void bindingOverrideSelectsBothManagerSubclassesBeforeInjectorCreation()
	{
		Map<Key<?>, Binding<?>> bindings = bindings(Elements.getElements(MicrobotBootstrap.applicationModule(
			new AbstractModule()
			{
				@Override
				protected void configure()
				{
					bind(LivePluginManager.class);
					bind(MicrobotPluginManager.class);
					bind(String.class).annotatedWith(Names.named("bootstrap-fixture")).toInstance("retained");
				}
			})));
		assertManagerOverride(bindings, LivePluginManager.class);
		assertManagerOverride(bindings, MicrobotPluginManager.class);
		assertEquals("retained", namedValue(bindings, String.class, "bootstrap-fixture"));
	}

	@Test
	public void sessionPathsMatchTheCoreConverter() throws Exception
	{
		MicrobotBootstrap.SessionFileConverter converter =
			new MicrobotBootstrap.SessionFileConverter(temporary.getRoot());
		assertEquals(new File(temporary.getRoot(), "named.session"), converter.convert("named.session"));
		assertEquals(new File("./local.session"), converter.convert("./local.session"));
		assertEquals(new File(".\\local.session"), converter.convert(".\\local.session"));
		File absolute = new File(temporary.getRoot(), "absolute.session");
		assertEquals(absolute, converter.convert(absolute.getAbsolutePath()));
		assertEquals(File.class, converter.valueType());
	}

	@Test(expected = ValueConversionException.class)
	public void rejectsADirectoryAsTheSessionFile()
	{
		new MicrobotBootstrap.SessionFileConverter(temporary.getRoot()).convert(temporary.getRoot().getAbsolutePath());
	}

	@Test(expected = OptionException.class)
	public void doesNotSilentlyAcceptAbbreviatedOrUnknownOptions()
	{
		MicrobotBootstrap.parseArguments(new String[]{"--develo"});
	}

	@Test
	public void developerModeRespectsTheLauncherVersion()
	{
		MicrobotBootstrap.ParsedArguments parsed = MicrobotBootstrap.parseArguments(new String[]{"--developer-mode"});
		assertTrue(MicrobotBootstrap.developerMode(parsed.options, null));
		assertFalse(MicrobotBootstrap.developerMode(parsed.options, "launcher-version"));
		assertFalse(MicrobotBootstrap.developerMode(MicrobotBootstrap.parseArguments(new String[0]).options, null));
		assertEquals(MicrobotBootstrap.class.desiredAssertionStatus(), MicrobotBootstrap.assertionsEnabled());
	}

	@Test
	public void helpReturnsWithoutCreatingAnInjectorOrStartingTheClient() throws Exception
	{
		PrintStream previousOutput = System.out;
		Locale previousLocale = Locale.getDefault();
		Object previousInjector = RuneLite.getInjector();
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8.name()))
		{
			System.setOut(captured);
			assertFalse(MicrobotBootstrap.start(new String[]{"--help"}));
			assertTrue(output.toString(StandardCharsets.UTF_8.name()).contains("sessionfile"));
			assertEquals(previousInjector, RuneLite.getInjector());
		}
		finally
		{
			System.setOut(previousOutput);
			Locale.setDefault(previousLocale);
		}
	}

	@Test
	public void supportsTheSameJavaVersionNotation()
	{
		assertEquals(8, MicrobotBootstrap.majorJavaVersion("1.8.0_202"));
		assertEquals(11, MicrobotBootstrap.majorJavaVersion("11.0.2"));
		assertEquals(17, MicrobotBootstrap.majorJavaVersion("17.0.20"));
		assertEquals(21, MicrobotBootstrap.majorJavaVersion("21"));
		assertEquals(-1, MicrobotBootstrap.majorJavaVersion("invalid"));
	}

	@Test
	public void bootstrapUsesPublicCoreStartupAndDoesNotReadRawVmArguments() throws Exception
	{
		Set<String> calls = new HashSet<>();
		visitClass(MicrobotBootstrap.class, new ClassVisitor(Opcodes.ASM9)
		{
			@Override
			public MethodVisitor visitMethod(int access, String name, String descriptor,
				String signature, String[] exceptions)
			{
				return new MethodVisitor(Opcodes.ASM9)
				{
					@Override
					public void visitMethodInsn(int opcode, String owner, String method,
						String methodDescriptor, boolean isInterface)
					{
						calls.add(owner + "." + method);
						assertFalse("Do not manipulate private upstream state", owner.startsWith("java/lang/reflect/"));
						assertFalse("Do not change JVM-global process control", "java/lang/System".equals(owner) && "exit".equals(method));
					}
				};
			}
		});
		assertTrue(calls.contains("net/runelite/client/RuneLite.setInjector"));
		assertTrue(calls.contains("net/runelite/client/RuneLite.start"));
		assertTrue(calls.contains("net/runelite/client/RuneLite.buildHttpClient"));
		assertTrue(calls.contains("com/google/inject/util/Modules.override"));
		assertTrue(calls.contains("com/google/inject/Guice.createInjector"));
		assertFalse(calls.contains("net/runelite/client/RuneLite.main"));
		assertFalse(calls.contains("java/lang/management/RuntimeMXBean.getInputArguments"));
		assertFalse(calls.contains("java/lang/String.join"));
	}

	private static Map<Key<?>, Binding<?>> bindings(List<Element> elements)
	{
		Map<Key<?>, Binding<?>> bindings = new HashMap<>();
		for (Element element : elements)
		{
			if (element instanceof Binding)
			{
				Binding<?> binding = (Binding<?>) element;
				bindings.put(binding.getKey(), binding);
			}
		}
		return bindings;
	}

	private static Object namedValue(Map<Key<?>, Binding<?>> bindings, Class<?> type, String name)
	{
		Binding<?> binding = bindings.get(Key.get(type, Names.named(name)));
		assertNotNull("Missing named option: " + name, binding);
		if (binding instanceof InstanceBinding)
		{
			return ((InstanceBinding<?>) binding).getInstance();
		}
		if (binding instanceof ProviderInstanceBinding)
		{
			return ((ProviderInstanceBinding<?>) binding).getUserSuppliedProvider().get();
		}
		fail("Unexpected option binding: " + binding);
		return null;
	}

	private static void assertManagerOverride(Map<Key<?>, Binding<?>> bindings, Class<?> base)
	{
		Binding<?> binding = bindings.get(Key.get(base));
		assertTrue("Manager needs a linked override: " + base.getSimpleName(), binding instanceof LinkedKeyBinding);
		Class<?> implementation = ((LinkedKeyBinding<?>) binding).getLinkedKey().getTypeLiteral().getRawType();
		assertTrue(base.isAssignableFrom(implementation));
		assertFalse("A separate subclass must supply deferred behavior", base.equals(implementation));
	}

	private static void visitClass(Class<?> type, ClassVisitor visitor) throws Exception
	{
		try (InputStream input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class"))
		{
			assertNotNull(input);
			new ClassReader(input).accept(visitor, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
		}
	}
}
