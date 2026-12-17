/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.offeraallfirst;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.RuneLite;

/** Blocking file operations; callers must use a background executor. */
@Slf4j
@Singleton
class OfferAllFirstSharedConfigStore
{
	private static final Object JVM_FILE_LOCK = new Object();
	private static final String SCHEMA_VERSION_KEY = "schemaVersion";
	private static final String SCHEMA_VERSION = "1";
	private static final Set<String> SHARED_KEYS = Set.of(
		OfferAllFirstConfig.ONLY_IN_TRADE_KEY, OfferAllFirstConfig.CUSTOM_DEPOSIT_AMOUNTS_KEY);
	private final Path directory;
	private final Path configPath;
	private final Path lockPath;

	@Inject
	OfferAllFirstSharedConfigStore()
	{
		this(RuneLite.PLUGIN_DATA.resolve("offer-all-first"));
	}

	OfferAllFirstSharedConfigStore(Path directory)
	{
		this.directory = directory;
		configPath = directory.resolve("shared-config.properties");
		lockPath = directory.resolve("shared-config.lck");
	}

	Optional<Map<String, String>> loadOrCreate(Map<String, String> defaults)
	{
		return access(defaults, null, null);
	}

	Optional<Map<String, String>> update(String key, String value, Map<String, String> defaults)
	{
		if (key == null || !SHARED_KEYS.contains(key) || value == null
			|| (OfferAllFirstConfig.ONLY_IN_TRADE_KEY.equals(key) && !validBoolean(value)))
		{
			return Optional.empty();
		}
		return access(defaults, key, value);
	}

	private Optional<Map<String, String>> access(Map<String, String> defaults, String key, String value)
	{
		// FileChannel.lock cannot wait for another lock in the same JVM. Serialize the few
		// local operations first, then use a stable file lock for other client processes.
		synchronized (JVM_FILE_LOCK)
		{
			try
			{
				Files.createDirectories(directory);
				try (FileChannel channel = FileChannel.open(lockPath,
					StandardOpenOption.CREATE, StandardOpenOption.WRITE);
					FileLock ignored = channel.lock())
				{
					final boolean missing = Files.notExists(configPath);
					final Map<String, String> current = missing ? validate(defaults) : load();
					if (current == null)
					{
						// Never turn an unreadable or unsupported file into this client's stale defaults.
						return Optional.empty();
					}
					if (key != null)
					{
						current.put(key, value);
					}
					if (missing || key != null)
					{
						store(current);
					}
					return Optional.of(Collections.unmodifiableMap(current));
				}
			}
			catch (IOException | IllegalArgumentException ex)
			{
				log.warn("Unable to read or update Offer All First shared configuration");
				return Optional.empty();
			}
		}
	}

	private Map<String, String> load() throws IOException
	{
		final Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8))
		{
			properties.load(reader);
		}
		if (!SCHEMA_VERSION.equals(properties.getProperty(SCHEMA_VERSION_KEY))
			|| properties.size() != SHARED_KEYS.size() + 1)
		{
			return null;
		}
		final Map<String, String> values = new LinkedHashMap<>();
		for (String key : SHARED_KEYS)
		{
			values.put(key, properties.getProperty(key));
		}
		return validate(values);
	}

	private static Map<String, String> validate(Map<String, String> values)
	{
		if (values == null || !SHARED_KEYS.equals(values.keySet())
			|| !validBoolean(values.get(OfferAllFirstConfig.ONLY_IN_TRADE_KEY))
			|| values.get(OfferAllFirstConfig.CUSTOM_DEPOSIT_AMOUNTS_KEY) == null)
		{
			return null;
		}
		return new LinkedHashMap<>(values);
	}

	private static boolean validBoolean(String value)
	{
		return "true".equals(value) || "false".equals(value);
	}

	private void store(Map<String, String> values) throws IOException
	{
		final Properties properties = new Properties();
		properties.putAll(values);
		properties.setProperty(SCHEMA_VERSION_KEY, SCHEMA_VERSION);
		final Path temporary = Files.createTempFile(directory, "shared-config-", ".tmp");
		try
		{
			try (FileOutputStream output = new FileOutputStream(temporary.toFile());
				Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8))
			{
				properties.store(writer, "Offer All First shared configuration");
				writer.flush();
				output.getChannel().force(true);
			}
			try
			{
				Files.move(temporary, configPath, StandardCopyOption.REPLACE_EXISTING,
					StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException ex)
			{
				Files.move(temporary, configPath, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		finally
		{
			Files.deleteIfExists(temporary);
		}
	}
}
