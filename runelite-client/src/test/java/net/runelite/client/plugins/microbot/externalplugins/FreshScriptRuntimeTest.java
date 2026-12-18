/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.externalplugins;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Verifies the real loader gives an unchanged JAR a separate runtime after reload. */
public class FreshScriptRuntimeTest
{
	private static final String CLASS_NAME = "freshruntime.FixturePlugin";
	private static final String ARTIFACT_ID = "fresh-runtime-fixture";

	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	private final List<Plugin> registered = new CopyOnWriteArrayList<>();
	private final List<Plugin> active = new CopyOnWriteArrayList<>();
	private PluginManager plugins;
	private LivePluginManager manager;

	@Before
	public void setUp() throws Exception
	{
		plugins = mock(PluginManager.class);
		when(plugins.getPlugins()).thenReturn(registered);
		when(plugins.getActivePlugins()).thenReturn(active);
		when(plugins.isPluginActive(any(Plugin.class)))
			.thenAnswer(call -> active.contains(call.getArgument(0)));
		when(plugins.isPluginEnabled(any(Plugin.class))).thenReturn(true);
		when(plugins.preparePlugin(any(), anyCollection())).thenAnswer(call ->
		{
			assertFalse(SwingUtilities.isEventDispatchThread());
			Class<? extends Plugin> type = call.getArgument(0);
			return type.getDeclaredConstructor().newInstance();
		});
		doAnswer(call ->
		{
			registered.add(call.getArgument(0));
			return null;
		}).when(plugins).add(any(Plugin.class));
		doAnswer(call ->
		{
			Plugin plugin = call.getArgument(0);
			registered.remove(plugin);
			return null;
		}).when(plugins).remove(any(Plugin.class));
		when(plugins.startPlugin(any(Plugin.class), eq(false))).thenAnswer(call ->
		{
			assertTrue(SwingUtilities.isEventDispatchThread());
			Plugin plugin = call.getArgument(0);
			if (active.contains(plugin))
			{
				return false;
			}
			active.add(plugin);
			plugin.getClass().getMethod("startUp").invoke(plugin);
			return true;
		});
		when(plugins.stopPlugin(any(Plugin.class))).thenAnswer(call ->
		{
			assertTrue(SwingUtilities.isEventDispatchThread());
			Plugin plugin = call.getArgument(0);
			if (!active.remove(plugin))
			{
				return false;
			}
			plugin.getClass().getMethod("shutDown").invoke(plugin);
			return true;
		});
		manager = new LivePluginManager(plugins, mock(ConfigManager.class),
			mock(EventBus.class), false, temporary.newFolder("plugins").toPath());
	}

	@After
	public void tearDown() throws Exception
	{
		if (manager != null)
		{
			success(manager.shutdown());
		}
		SwingUtilities.invokeAndWait(() -> { });
	}

	@Test
	public void unchangedJarReloadResetsStaticAndInstanceStateAfterStop() throws Exception
	{
		success(manager.install(fixtureJar()));
		Plugin original = onlyPlugin();
		Object originalScript = original.getClass().getField("script").get(original);
		assertEquals(1, counter(original, "sharedCount"));
		assertEquals(1, counter(original, "runCount"));

		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				assertTrue(plugins.stopPlugin(original));
				assertTrue(plugins.startPlugin(original, false));
				assertTrue(plugins.stopPlugin(original));
			}
			catch (Exception failure)
			{
				throw new AssertionError(failure);
			}
		});
		assertEquals(2, counter(original, "sharedCount"));
		assertEquals(2, counter(original, "runCount"));
		success(manager.rescan());
		assertSame(original, onlyPlugin());
		assertEquals(2, counter(original, "sharedCount"));

		success(manager.reload(ARTIFACT_ID));
		Plugin replacement = onlyPlugin();
		assertNotSame(original, replacement);
		assertNotSame(original.getClass(), replacement.getClass());
		assertNotSame(original.getClass().getClassLoader(),
			replacement.getClass().getClassLoader());
		assertNotSame(originalScript, replacement.getClass().getField("script").get(replacement));
		assertEquals(0, counter(replacement, "sharedCount"));
		assertEquals(0, counter(replacement, "runCount"));
		assertFalse(active.contains(replacement));
		assertEquals(2, counter(original, "sharedCount"));
	}

	private Plugin onlyPlugin()
	{
		assertEquals(1, registered.size());
		return registered.get(0);
	}

	private static int counter(Plugin plugin, String field) throws Exception
	{
		return plugin.getClass().getField(field).getInt(plugin);
	}

	private static void success(CompletableFuture<OperationResult> operation) throws Exception
	{
		OperationResult result = operation.get(10, TimeUnit.SECONDS);
		assertTrue(result.getMessage(), result.isSuccess());
	}

	private Path fixtureJar() throws Exception
	{
		String type = CLASS_NAME.replace('.', '/');
		ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC, type, null,
			"net/runelite/client/plugins/Plugin", null);
		AnnotationVisitor descriptor = writer.visitAnnotation(
			"Lnet/runelite/client/plugins/PluginDescriptor;", true);
		descriptor.visit("name", "Fresh runtime fixture");
		descriptor.visit("isExternal", true);
		descriptor.visit("minClientVersion", "1.0.0");
		descriptor.visitEnd();
		writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
			"sharedCount", "I", null, null).visitEnd();
		writer.visitField(Opcodes.ACC_PUBLIC, "runCount", "I", null, null).visitEnd();
		writer.visitField(Opcodes.ACC_PUBLIC, "script", "Ljava/lang/Object;", null, null).visitEnd();
		MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
		constructor.visitCode();
		constructor.visitVarInsn(Opcodes.ALOAD, 0);
		constructor.visitMethodInsn(Opcodes.INVOKESPECIAL,
			"net/runelite/client/plugins/Plugin", "<init>", "()V", false);
		constructor.visitVarInsn(Opcodes.ALOAD, 0);
		constructor.visitTypeInsn(Opcodes.NEW, "java/lang/Object");
		constructor.visitInsn(Opcodes.DUP);
		constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
		constructor.visitFieldInsn(Opcodes.PUTFIELD, type, "script", "Ljava/lang/Object;");
		constructor.visitInsn(Opcodes.RETURN);
		constructor.visitMaxs(0, 0);
		constructor.visitEnd();
		MethodVisitor start = writer.visitMethod(Opcodes.ACC_PUBLIC, "startUp", "()V", null, null);
		start.visitCode();
		start.visitFieldInsn(Opcodes.GETSTATIC, type, "sharedCount", "I");
		start.visitInsn(Opcodes.ICONST_1);
		start.visitInsn(Opcodes.IADD);
		start.visitFieldInsn(Opcodes.PUTSTATIC, type, "sharedCount", "I");
		start.visitVarInsn(Opcodes.ALOAD, 0);
		start.visitInsn(Opcodes.DUP);
		start.visitFieldInsn(Opcodes.GETFIELD, type, "runCount", "I");
		start.visitInsn(Opcodes.ICONST_1);
		start.visitInsn(Opcodes.IADD);
		start.visitFieldInsn(Opcodes.PUTFIELD, type, "runCount", "I");
		start.visitInsn(Opcodes.RETURN);
		start.visitMaxs(0, 0);
		start.visitEnd();
		MethodVisitor stop = writer.visitMethod(Opcodes.ACC_PUBLIC, "shutDown", "()V", null, null);
		stop.visitCode();
		stop.visitInsn(Opcodes.RETURN);
		stop.visitMaxs(0, 0);
		stop.visitEnd();
		writer.visitEnd();

		Manifest manifest = new Manifest();
		manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		manifest.getMainAttributes().putValue("Microbot-Plugin-Id", ARTIFACT_ID);
		manifest.getMainAttributes().putValue("Microbot-Plugin-Class", CLASS_NAME);
		Path jar = temporary.getRoot().toPath().resolve("fixture.jar");
		try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar), manifest))
		{
			output.putNextEntry(new JarEntry(type + ".class"));
			output.write(writer.toByteArray());
			output.closeEntry();
		}
		return jar;
	}
}
