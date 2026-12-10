/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Optional;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BankValueHighlighterSharedConfigStoreTest
{
	@Rule
	public TemporaryFolder temporaryFolder = new TemporaryFolder();

	@Test
	public void roundTripsSharedConfiguration() throws Exception
	{
		BankValueHighlighterSharedConfigStore store = new BankValueHighlighterSharedConfigStore(
			temporaryFolder.newFolder("shared").toPath());

		assertTrue(store.write(new BankValueHighlighterSharedConfig(250000, false,
			"Abyssal whip (4151)")));
		Optional<BankValueHighlighterSharedConfig> loaded = store.read();

		assertTrue(loaded.isPresent());
		assertEquals(250000, loaded.get().getMinimumStackValue());
		assertFalse(loaded.get().isHighlightBankInventory());
		assertEquals("Abyssal whip (4151)", loaded.get().getFilteredItems());
	}

	@Test
	public void ignoresMalformedConfiguration() throws Exception
	{
		java.nio.file.Path directory = temporaryFolder.newFolder("invalid").toPath();
		Files.write(directory.resolve("shared-config.properties"),
			"schemaVersion=1\nminimumStackValue=bad\n".getBytes(StandardCharsets.UTF_8));
		BankValueHighlighterSharedConfigStore store =
			new BankValueHighlighterSharedConfigStore(directory);

		assertFalse(store.read().isPresent());
	}
}
