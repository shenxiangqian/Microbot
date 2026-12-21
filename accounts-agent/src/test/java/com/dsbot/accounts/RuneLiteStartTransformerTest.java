package com.dsbot.accounts;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeNotNull;

public class RuneLiteStartTransformerTest
{
	@Test
	public void adaptsTheActualCompiledUpstreamClassAtExactlyOneCallSite() throws Exception
	{
		String clientClass = System.getProperty("accounts.clientClass");
		assumeNotNull(clientClass);
		assertSingleAdaptation(Files.readAllBytes(Path.of(clientClass)));
	}

	@Test
	public void adaptsTheStandaloneStartupContractAtExactlyOneCallSite()
	{
		assertSingleAdaptation(startupFixture());
	}

	private static void assertSingleAdaptation(byte[] original)
	{
		byte[] transformed = RuneLiteStartTransformer.rewrite(original);
		assertNotNull(transformed);
		ClassNode before = read(original);
		ClassNode after = read(transformed);
		assertEquals(before.methods.size(), after.methods.size());
		int adapted = 0;
		for (int index = 0; index < before.methods.size(); index++)
		{
			MethodNode originalMethod = before.methods.get(index);
			MethodNode changedMethod = after.methods.get(index);
			assertEquals(originalMethod.maxStack, changedMethod.maxStack);
			assertEquals(originalMethod.maxLocals, changedMethod.maxLocals);
			assertEquals(originalMethod.instructions.size(), changedMethod.instructions.size());
			for (int instruction = 0; instruction < changedMethod.instructions.size(); instruction++)
			{
				if (changedMethod.instructions.get(instruction) instanceof MethodInsnNode)
				{
					MethodInsnNode call = (MethodInsnNode) changedMethod.instructions.get(instruction);
					if (RuneLiteStartTransformer.RUNTIME.equals(call.owner))
					{
						adapted++;
						assertEquals("start", changedMethod.name);
						assertEquals("()V", changedMethod.desc);
						assertEquals("setJagexUserHome", call.name);
						assertEquals(RuneLiteStartTransformer.PROPERTY_DESCRIPTOR, call.desc);
						MethodInsnNode previous = (MethodInsnNode) originalMethod.instructions.get(instruction);
						assertEquals("java/lang/System", previous.owner);
						assertEquals("setProperty", previous.name);
					}
				}
			}
		}
		assertEquals(1, adapted);
	}

	@Test
	public void rejectsMissingDuplicateOrReorderedHookWithoutReturningPartiallyPatchedBytes() throws Exception
	{
		byte[] original = startupFixture();
		for (int mutation = 0; mutation < 3; mutation++)
		{
			ClassNode type = read(original);
			MethodNode start = type.methods.stream().filter(method -> "start".equals(method.name)
				&& "()V".equals(method.desc)).findFirst().get();
			for (int index = 0; index < start.instructions.size(); index++)
			{
				if (start.instructions.get(index) instanceof LdcInsnNode)
				{
					LdcInsnNode literal = (LdcInsnNode) start.instructions.get(index);
					if ("jagex.userhome".equals(literal.cst))
					{
						if (mutation == 0)
						{
							literal.cst = "changed.home";
						}
						else if (mutation == 1)
						{
							InsnList duplicate = new InsnList();
							duplicate.add(new LdcInsnNode("jagex.userhome"));
							duplicate.add(new FieldInsnNode(Opcodes.GETSTATIC, RuneLiteStartTransformer.TARGET,
								"RUNELITE_DIR", "Ljava/io/File;"));
							duplicate.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/io/File",
								"getAbsolutePath", "()Ljava/lang/String;", false));
							duplicate.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System",
								"setProperty", RuneLiteStartTransformer.PROPERTY_DESCRIPTOR, false));
							duplicate.add(new InsnNode(Opcodes.POP));
							start.instructions.insert(duplicate);
						}
						break;
					}
				}
			}
			if (mutation == 2)
			{
				for (int index = 0; index < start.instructions.size(); index++)
				{
					if (start.instructions.get(index) instanceof MethodInsnNode)
					{
						MethodInsnNode call = (MethodInsnNode) start.instructions.get(index);
						if ("copyJagexCache".equals(call.name))
						{
							start.instructions.remove(call);
							start.instructions.insertBefore(start.instructions.getLast(), call);
							break;
						}
					}
				}
			}
			ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
			type.accept(writer);
			try
			{
				RuneLiteStartTransformer.rewrite(writer.toByteArray());
				fail("Expected an unsupported startup contract to be rejected");
			}
			catch (IllegalStateException expected)
			{
				assertTrue(expected.getMessage().startsWith("ACCOUNTS_TRANSFORM_MISMATCH:"));
			}
		}
	}

	@Test
	public void ignoresOtherClassesAndDoesNotLeakConversionExceptions()
	{
		RuneLiteStartTransformer transformer = new RuneLiteStartTransformer();
		assertNull(transformer.transform(getClass().getClassLoader(), "example/Unrelated", null, null, new byte[0]));
		assertNull(transformer.transform(getClass().getClassLoader(), RuneLiteStartTransformer.TARGET,
			null, null, new byte[0]));
	}

	private static ClassNode read(byte[] bytes)
	{
		ClassNode type = new ClassNode(Opcodes.ASM9);
		new ClassReader(bytes).accept(type, 0);
		return type;
	}

	/** A valid local contract fixture keeps the Agent project independent of any client checkout. */
	private static byte[] startupFixture()
	{
		ClassWriter writer = new ClassWriter(0);
		writer.visit(Opcodes.V11, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
			RuneLiteStartTransformer.TARGET, null, "java/lang/Object", null);
		writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
			"RUNELITE_DIR", "Ljava/io/File;", null, null).visitEnd();
		writer.visitField(Opcodes.ACC_PRIVATE, "client", "Lnet/runelite/api/Client;", null, null).visitEnd();

		MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
		constructor.visitCode();
		constructor.visitVarInsn(Opcodes.ALOAD, 0);
		constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
		constructor.visitInsn(Opcodes.RETURN);
		constructor.visitMaxs(1, 1);
		constructor.visitEnd();

		MethodVisitor initializer = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
		initializer.visitCode();
		initializer.visitTypeInsn(Opcodes.NEW, "java/io/File");
		initializer.visitInsn(Opcodes.DUP);
		initializer.visitLdcInsn(".");
		initializer.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/lang/String;)V", false);
		initializer.visitFieldInsn(Opcodes.PUTSTATIC, RuneLiteStartTransformer.TARGET, "RUNELITE_DIR", "Ljava/io/File;");
		initializer.visitInsn(Opcodes.RETURN);
		initializer.visitMaxs(3, 0);
		initializer.visitEnd();

		MethodVisitor migration = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
			"copyJagexCache", "()V", null, null);
		migration.visitCode();
		migration.visitInsn(Opcodes.RETURN);
		migration.visitMaxs(0, 0);
		migration.visitEnd();

		MethodVisitor start = writer.visitMethod(Opcodes.ACC_PUBLIC, "start", "()V", null,
			new String[]{"java/lang/Exception"});
		start.visitCode();
		start.visitMethodInsn(Opcodes.INVOKESTATIC, RuneLiteStartTransformer.TARGET, "copyJagexCache", "()V", false);
		start.visitLdcInsn("jagex.disableBouncyCastle");
		start.visitLdcInsn("true");
		start.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty",
			RuneLiteStartTransformer.PROPERTY_DESCRIPTOR, false);
		start.visitInsn(Opcodes.POP);
		start.visitLdcInsn("jagex.userhome");
		start.visitFieldInsn(Opcodes.GETSTATIC, RuneLiteStartTransformer.TARGET, "RUNELITE_DIR", "Ljava/io/File;");
		start.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "getAbsolutePath", "()Ljava/lang/String;", false);
		start.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty",
			RuneLiteStartTransformer.PROPERTY_DESCRIPTOR, false);
		start.visitInsn(Opcodes.POP);
		start.visitVarInsn(Opcodes.ALOAD, 0);
		start.visitFieldInsn(Opcodes.GETFIELD, RuneLiteStartTransformer.TARGET, "client", "Lnet/runelite/api/Client;");
		start.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/runelite/api/Client", "initialize", "()V", true);
		start.visitInsn(Opcodes.RETURN);
		start.visitMaxs(2, 1);
		start.visitEnd();
		writer.visitEnd();
		return writer.toByteArray();
	}
}
