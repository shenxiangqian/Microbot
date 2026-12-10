/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import net.runelite.client.config.ConfigManager;
import org.junit.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BankValueHighlighterConfigMigrationTest
{
	@Test
	public void copiesCurrentTradeMasterThresholdOnFirstStart()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("bankValueHighlighter", "minimumStackValue")).thenReturn("100000");
		when(manager.getConfiguration("tradeMaster", "highValueBankThreshold")).thenReturn("250000");
		BankValueHighlighterConfigMigration.migrate(manager);
		verify(manager).setConfiguration("bankValueHighlighter", "minimumStackValue", 250000);
		verify(manager).setConfiguration("bankValueHighlighter", "tradeMasterThresholdMigrated", true);
	}

	@Test
	public void preservesExistingCustomHighlightThreshold()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("bankValueHighlighter", "minimumStackValue")).thenReturn("200000");
		when(manager.getConfiguration("tradeMaster", "highValueBankThreshold")).thenReturn("250000");
		BankValueHighlighterConfigMigration.migrate(manager);
		verify(manager, never()).setConfiguration("bankValueHighlighter", "minimumStackValue", 250000);
		verify(manager).setConfiguration("bankValueHighlighter", "tradeMasterThresholdMigrated", true);
	}

	@Test
	public void fallsBackToLegacyThreshold()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("quickWorldHopDialog", "highValueBankThreshold")).thenReturn("350000");
		BankValueHighlighterConfigMigration.migrate(manager);
		verify(manager).setConfiguration("bankValueHighlighter", "minimumStackValue", 350000);
	}

	@Test
	public void migrationOnlyRunsOnce()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("bankValueHighlighter", "tradeMasterThresholdMigrated")).thenReturn("true");
		BankValueHighlighterConfigMigration.migrate(manager);
		verify(manager, never()).setConfiguration(anyString(), anyString(), any());
	}
}
