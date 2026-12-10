/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import net.runelite.client.config.ConfigManager;
import org.junit.Test;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TradeMasterConfigMigrationTest
{
	@Test
	public void migratesLegacyStatisticsThresholdIndependentlyFromHighlighter()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("tradeMaster", "highValueBankThreshold")).thenReturn("100000");
		when(manager.getConfiguration("bankValueHighlighter", "minimumStackValue")).thenReturn("200000");
		when(manager.getConfiguration("quickWorldHopDialog", "highValueBankThreshold")).thenReturn("300000");
		when(manager.getConfiguration("quickWorldHopDialog", "depositInventoryBeforeHop")).thenReturn("true");
		TradeMasterConfigMigration.migrate(manager);
		verify(manager).setConfiguration("tradeMaster", "highValueBankThreshold", 300000);
		verify(manager).setConfiguration("tradeMaster", "depositInventoryBeforeHop", true);
		verify(manager).setConfiguration("tradeMaster", "legacySettingsMigrated", true);
	}

	@Test
	public void migratesLegacyStatisticsThreshold()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("bankValueHighlighter", "minimumStackValue")).thenReturn("-1");
		when(manager.getConfiguration("quickWorldHopDialog", "highValueBankThreshold")).thenReturn("450000");
		TradeMasterConfigMigration.migrate(manager);
		verify(manager).setConfiguration("tradeMaster", "highValueBankThreshold", 450000);
	}

	@Test
	public void defaultsWhenLegacyValuesAreInvalid()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("bankValueHighlighter", "minimumStackValue")).thenReturn("invalid");
		when(manager.getConfiguration("quickWorldHopDialog", "highValueBankThreshold")).thenReturn("2147483648");
		TradeMasterConfigMigration.migrate(manager);
		verify(manager).setConfiguration("tradeMaster", "highValueBankThreshold", 100000);
	}

	@Test
	public void preservesCustomNewThreshold()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("tradeMaster", "highValueBankThreshold")).thenReturn("0");
		TradeMasterConfigMigration.migrate(manager);
		verify(manager, never()).setConfiguration("tradeMaster", "highValueBankThreshold", 100000);
		verify(manager).setConfiguration("tradeMaster", "legacySettingsMigrated", true);
	}

	@Test
	public void neverRepeatsMigrationAfterMarkerIsWritten()
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration("tradeMaster", "legacySettingsMigrated")).thenReturn("true");
		TradeMasterConfigMigration.migrate(manager);
		verify(manager, never()).setConfiguration(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
	}
}
