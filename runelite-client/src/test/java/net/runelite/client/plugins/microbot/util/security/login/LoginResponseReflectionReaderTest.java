package net.runelite.client.plugins.microbot.util.security.login;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class LoginResponseReflectionReaderTest
{
	@Test
	public void readsAndCachesMappedStaticStringFields()
	{
		LoginResponseReflectionReader reader = new LoginResponseReflectionReader(mapping(
			"first", "second", "third"));
		FakeLoginFields.first = "one";
		FakeLoginFields.second = "two";
		FakeLoginFields.third = "three";

		LoginResponseReflectionReader.ReadResult firstRead =
			reader.readFromClassLoaderOnClientThread(getClass().getClassLoader());
		assertTrue(firstRead.isAvailable());
		assertEquals(Arrays.asList("one", "two", "three"), firstRead.getLines());

		FakeLoginFields.second = "updated";
		LoginResponseReflectionReader.ReadResult secondRead =
			reader.readFromClassLoaderOnClientThread(getClass().getClassLoader());
		assertEquals(Arrays.asList("one", "updated", "three"), secondRead.getLines());
	}

	@Test
	public void unavailableWhenMappingDoesNotResolve()
	{
		LoginResponseReflectionReader reader = new LoginResponseReflectionReader(mapping(
			"first", "missing", "third"));

		LoginResponseReflectionReader.ReadResult result =
			reader.readFromClassLoaderOnClientThread(getClass().getClassLoader());

		assertFalse(result.isAvailable());
		assertTrue(result.getLines().isEmpty());
	}

	@Test
	public void bundledMappingTargetsCurrentInjectedClientVersion()
	{
		LoginResponseReflectionReader.Mapping mapping = LoginResponseReflectionReader.Mapping.load();

		assertNotNull(mapping);
		assertEquals(
			System.getProperty("runelite.injected-client.version"),
			mapping.getInjectedClientVersion());
		assertEquals("by", mapping.getOwner());
		assertEquals("cx", mapping.getLine1());
		assertEquals("cu", mapping.getLine2());
		assertEquals("cf", mapping.getLine3());
	}

	@Test
	public void bundledMappingFollowsLoginResponseWriterArgumentOrder() throws IOException
	{
		LoginResponseReflectionReader.Mapping mapping = LoginResponseReflectionReader.Mapping.load();
		assertNotNull(mapping);
		Map<Integer, String> fieldsByArgument = new HashMap<>();
		// bx.az handles server login results through this writer. Inspect bytes only:
		// reflecting or invoking it would initialize the real game client's static state.
		try (InputStream input = getClass().getResourceAsStream("/qx.class"))
		{
			assertNotNull("Injected login response writer must be on the test classpath", input);
			new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9)
			{
				@Override
				public MethodVisitor visitMethod(int access, String name, String descriptor,
					String signature, String[] exceptions)
				{
					if (!name.equals("ai")
						|| !descriptor.equals("(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V"))
					{
						return null;
					}
					return new MethodVisitor(Opcodes.ASM9)
					{
						private int loadedArgument = -1;

						@Override
						public void visitVarInsn(int opcode, int variable)
						{
							loadedArgument = opcode == Opcodes.ALOAD ? variable : -1;
						}

						@Override
						public void visitFieldInsn(int opcode, String owner, String name, String descriptor)
						{
							if (opcode == Opcodes.PUTSTATIC && descriptor.equals("Ljava/lang/String;"))
							{
								fieldsByArgument.put(loadedArgument, owner + "." + name);
							}
						}
						};
					}
				}, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
		}
		assertEquals(mapping.getOwner() + "." + mapping.getLine1(), fieldsByArgument.get(0));
		assertEquals(mapping.getOwner() + "." + mapping.getLine2(), fieldsByArgument.get(1));
		assertEquals(mapping.getOwner() + "." + mapping.getLine3(), fieldsByArgument.get(2));
	}

	@Test
	public void bundledMappingResolvesAgainstInjectedClientJar() throws ReflectiveOperationException
	{
		LoginResponseReflectionReader.Mapping mapping = LoginResponseReflectionReader.Mapping.load();
		assertNotNull(mapping);

		Class<?> owner = Class.forName(mapping.getOwner(), false, getClass().getClassLoader());
		for (String fieldName : Arrays.asList(mapping.getLine1(), mapping.getLine2(), mapping.getLine3()))
		{
			Field field = owner.getDeclaredField(fieldName);
			assertEquals(String.class, field.getType());
			assertTrue(Modifier.isStatic(field.getModifiers()));
		}
	}

	private static LoginResponseReflectionReader.Mapping mapping(
		String line1,
		String line2,
		String line3)
	{
		return new LoginResponseReflectionReader.Mapping(
			"test",
			FakeLoginFields.class.getName(),
			line1,
			line2,
			line3);
	}

	private static final class FakeLoginFields
	{
		private static String first;
		private static String second;
		private static String third;
	}
}
