/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.RuneLite;

@Slf4j
@Singleton
class BankValueHighlighterSharedConfigStore
{
	private static final String DIRECTORY_NAME = "bank-value-highlighter";
	private static final String CONFIG_FILE_NAME = "shared-config.properties";
	private static final String LOCK_FILE_NAME = "shared-config.lck";
	private static final String SCHEMA_VERSION_KEY = "schemaVersion";
	private static final String SCHEMA_VERSION = "1";
	private static final String REVISION_KEY = "revision";
	private static final String SOURCE_KEY = "source";
	private static final String MINIMUM_STACK_VALUE_KEY = "minimumStackValue";
	private static final String HIGHLIGHT_BANK_INVENTORY_KEY = "highlightBankInventory";
	private static final String FILTERED_ITEMS_KEY = "filteredItems";

	private final Path directory;
	private final Path configPath;
	private final Path lockPath;
	private final String sourceId = UUID.randomUUID().toString();

	@Inject
	BankValueHighlighterSharedConfigStore()
	{
		this(RuneLite.PLUGIN_DATA.resolve(DIRECTORY_NAME));
	}

	BankValueHighlighterSharedConfigStore(Path directory)
	{
		this.directory = directory;
		configPath = directory.resolve(CONFIG_FILE_NAME);
		lockPath = directory.resolve(LOCK_FILE_NAME);
	}

	synchronized Optional<BankValueHighlighterSharedConfig> read()
	{
		if (!Files.isRegularFile(configPath))
		{
			return Optional.empty();
		}

		try
		{
			Files.createDirectories(directory);
			try (FileChannel lockChannel = FileChannel.open(lockPath,
				StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				FileLock ignored = lockChannel.lock())
			{
				final Properties properties = new Properties();
				try (FileInputStream input = new FileInputStream(configPath.toFile());
					InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8))
				{
					properties.load(reader);
				}
				return parse(properties);
			}
		}
		catch (Exception ex)
		{
			log.warn("Unable to read shared bank value highlighter configuration", ex);
			return Optional.empty();
		}
	}

	synchronized boolean write(BankValueHighlighterSharedConfig config)
	{
		Path tempPath = null;
		try
		{
			Files.createDirectories(directory);
			try (FileChannel lockChannel = FileChannel.open(lockPath,
				StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				FileLock ignored = lockChannel.lock())
			{
				final Properties properties = new Properties();
				properties.setProperty(SCHEMA_VERSION_KEY, SCHEMA_VERSION);
				properties.setProperty(REVISION_KEY, UUID.randomUUID().toString());
				properties.setProperty(SOURCE_KEY, sourceId);
				properties.setProperty(MINIMUM_STACK_VALUE_KEY,
					Integer.toString(config.getMinimumStackValue()));
				properties.setProperty(HIGHLIGHT_BANK_INVENTORY_KEY,
					Boolean.toString(config.isHighlightBankInventory()));
				properties.setProperty(FILTERED_ITEMS_KEY, config.getFilteredItems());

				tempPath = Files.createTempFile(directory, "shared-config-", ".tmp");
				try (FileOutputStream output = new FileOutputStream(tempPath.toFile());
					OutputStreamWriter writer = new OutputStreamWriter(output, StandardCharsets.UTF_8))
				{
					properties.store(writer, "Bank Value Highlighter shared configuration");
					writer.flush();
					output.getChannel().force(true);
				}
				moveIntoPlace(tempPath);
				tempPath = null;
				return true;
			}
		}
		catch (Exception ex)
		{
			log.warn("Unable to write shared bank value highlighter configuration", ex);
			return false;
		}
		finally
		{
			if (tempPath != null)
			{
				try
				{
					Files.deleteIfExists(tempPath);
				}
				catch (Exception ex)
				{
					log.debug("Unable to remove temporary shared configuration", ex);
				}
			}
		}
	}

	private void moveIntoPlace(Path tempPath) throws java.io.IOException
	{
		try
		{
			Files.move(tempPath, configPath, StandardCopyOption.REPLACE_EXISTING,
				StandardCopyOption.ATOMIC_MOVE);
		}
		catch (AtomicMoveNotSupportedException ex)
		{
			Files.move(tempPath, configPath, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static Optional<BankValueHighlighterSharedConfig> parse(Properties properties)
	{
		if (!SCHEMA_VERSION.equals(properties.getProperty(SCHEMA_VERSION_KEY)))
		{
			return Optional.empty();
		}
		final int minimumStackValue = Integer.parseInt(
			properties.getProperty(MINIMUM_STACK_VALUE_KEY));
		if (minimumStackValue < 0)
		{
			return Optional.empty();
		}
		final String inventoryValue = properties.getProperty(HIGHLIGHT_BANK_INVENTORY_KEY);
		if (!"true".equalsIgnoreCase(inventoryValue) && !"false".equalsIgnoreCase(inventoryValue))
		{
			return Optional.empty();
		}
		return Optional.of(new BankValueHighlighterSharedConfig(minimumStackValue,
			Boolean.parseBoolean(inventoryValue), properties.getProperty(FILTERED_ITEMS_KEY, "")));
	}
}
