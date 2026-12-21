package com.dsbot.accounts;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** A single narrowly validated call-site change, with no frame or control-flow changes. */
final class RuneLiteStartTransformer implements ClassFileTransformer
{
	static final String TARGET = "net/runelite/client/RuneLite";
	static final String PROPERTY_DESCRIPTOR = "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;";
	static final String RUNTIME = "com/dsbot/accounts/AccountsRuntime";

	@Override
	public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
		ProtectionDomain domain, byte[] bytes)
	{
		if (!TARGET.equals(name))
		{
			return null;
		}
		try
		{
			byte[] transformed = redefined == null ? rewrite(bytes) : null;
			AgentBridge.transformed(loader, transformed != null);
			return transformed;
		}
		catch (RuntimeException | LinkageError failure)
		{
			// JVM may ignore conversion errors; requireReady is the explicit startup gate.
			AgentBridge.transformed(loader, false);
			return null;
		}
	}

	static byte[] rewrite(byte[] bytes)
	{
		ClassReader reader = new ClassReader(bytes);
		ClassNode type = new ClassNode(Opcodes.ASM9);
		reader.accept(type, 0);
		if (!TARGET.equals(type.name))
		{
			throw mismatch();
		}
		MethodNode start = null;
		for (MethodNode method : type.methods)
		{
			if ("start".equals(method.name) && "()V".equals(method.desc))
			{
				if (start != null || (method.access & Opcodes.ACC_STATIC) != 0)
				{
					throw mismatch();
				}
				start = method;
			}
		}
		if (start == null)
		{
			throw mismatch();
		}
		int literalCount = 0;
		int migrationCount = 0;
		int initializeCount = 0;
		int assignmentCount = 0;
		int migrationIndex = -1;
		int initializeIndex = -1;
		int assignmentIndex = -1;
		MethodInsnNode assignment = null;
		for (int index = 0; index < start.instructions.size(); index++)
		{
			AbstractInsnNode instruction = start.instructions.get(index);
			if (instruction instanceof LdcInsnNode && "jagex.userhome".equals(((LdcInsnNode) instruction).cst))
			{
				literalCount++;
			}
			if (!(instruction instanceof MethodInsnNode))
			{
				continue;
			}
			MethodInsnNode call = (MethodInsnNode) instruction;
			if (call.getOpcode() == Opcodes.INVOKESTATIC && TARGET.equals(call.owner)
				&& "copyJagexCache".equals(call.name) && "()V".equals(call.desc))
			{
				migrationCount++;
				migrationIndex = index;
			}
			if (call.getOpcode() == Opcodes.INVOKEINTERFACE && "net/runelite/api/Client".equals(call.owner)
				&& "initialize".equals(call.name) && "()V".equals(call.desc))
			{
				initializeCount++;
				initializeIndex = index;
			}
			if (call.getOpcode() == Opcodes.INVOKESTATIC && "java/lang/System".equals(call.owner)
				&& "setProperty".equals(call.name) && PROPERTY_DESCRIPTOR.equals(call.desc)
				&& expectedArguments(call))
			{
				assignment = call;
				assignmentCount++;
				assignmentIndex = index;
			}
		}
		if (literalCount != 1 || assignmentCount != 1 || migrationCount != 1 || initializeCount != 1
			|| !(migrationIndex < assignmentIndex && assignmentIndex < initializeIndex))
		{
			throw mismatch();
		}
		assignment.owner = RUNTIME;
		assignment.name = "setJagexUserHome";
		assignment.itf = false;
		ClassWriter writer = new ClassWriter(reader, 0);
		type.accept(writer);
		return writer.toByteArray();
	}

	private static boolean expectedArguments(MethodInsnNode call)
	{
		AbstractInsnNode value = previousInstruction(call);
		AbstractInsnNode field = previousInstruction(value);
		AbstractInsnNode key = previousInstruction(field);
		if (!(value instanceof MethodInsnNode) || !(field instanceof FieldInsnNode)
			|| !(key instanceof LdcInsnNode))
		{
			return false;
		}
		MethodInsnNode absolute = (MethodInsnNode) value;
		FieldInsnNode directory = (FieldInsnNode) field;
		return absolute.getOpcode() == Opcodes.INVOKEVIRTUAL && "java/io/File".equals(absolute.owner)
			&& "getAbsolutePath".equals(absolute.name) && "()Ljava/lang/String;".equals(absolute.desc)
			&& directory.getOpcode() == Opcodes.GETSTATIC && TARGET.equals(directory.owner)
			&& "RUNELITE_DIR".equals(directory.name) && "Ljava/io/File;".equals(directory.desc)
			&& "jagex.userhome".equals(((LdcInsnNode) key).cst);
	}

	private static AbstractInsnNode previousInstruction(AbstractInsnNode instruction)
	{
		if (instruction == null)
		{
			return null;
		}
		AbstractInsnNode previous = instruction.getPrevious();
		while (previous != null && previous.getOpcode() < 0)
		{
			previous = previous.getPrevious();
		}
		return previous;
	}

	private static IllegalStateException mismatch()
	{
		return new IllegalStateException("ACCOUNTS_TRANSFORM_MISMATCH: The client startup contract changed.");
	}
}
