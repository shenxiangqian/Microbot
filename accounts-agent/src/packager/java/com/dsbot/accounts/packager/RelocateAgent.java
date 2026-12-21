package com.dsbot.accounts.packager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Build-only class relocation; no downloads or application code execution. */
public final class RelocateAgent
{
	private static final String SOURCE = "org/objectweb/asm/";
	private static final String PRIVATE = "com/dsbot/accounts/internal/asm/";

	private RelocateAgent()
	{
	}

	public static void main(String[] arguments) throws IOException
	{
		Path output = Path.of(arguments[0]);
		Set<String> written = new HashSet<>();
		for (int index = 1; index < arguments.length; index++)
		{
			Path input = Path.of(arguments[index]);
			if (Files.isDirectory(input))
			{
				try (Stream<Path> files = Files.walk(input))
				{
					for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile).sorted()::iterator)
					{
						if (file.toString().endsWith(".class"))
						{
							write(output, Files.readAllBytes(file), written);
						}
					}
				}
			}
			else
			{
				try (JarFile jar = new JarFile(input.toFile()))
				{
					for (JarEntry entry : (Iterable<JarEntry>) jar.stream().sorted(
						java.util.Comparator.comparing(JarEntry::getName))::iterator)
					{
						if (!entry.isDirectory() && entry.getName().endsWith(".class")
							&& entry.getName().startsWith(SOURCE))
						{
							try (InputStream stream = jar.getInputStream(entry))
							{
								write(output, stream.readAllBytes(), written);
							}
						}
					}
				}
			}
		}
	}

	private static void write(Path output, byte[] bytes, Set<String> written) throws IOException
	{
		ClassReader reader = new ClassReader(bytes);
		Remapper remapper = new Remapper()
		{
			@Override
			public String map(String internalName)
			{
				return internalName.startsWith(SOURCE) ? PRIVATE + internalName.substring(SOURCE.length()) : internalName;
			}
		};
		String name = remapper.map(reader.getClassName()) + ".class";
		if (!written.add(name))
		{
			throw new IOException("Duplicate class in the accounts agent: " + name);
		}
		ClassWriter writer = new ClassWriter(0);
		reader.accept(new ClassRemapper(writer, remapper), 0);
		Path destination = output.resolve(name);
		Files.createDirectories(destination.getParent());
		Files.write(destination, writer.toByteArray());
	}
}
