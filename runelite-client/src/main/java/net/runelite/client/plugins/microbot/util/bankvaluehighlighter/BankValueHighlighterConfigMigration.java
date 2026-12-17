/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import net.runelite.client.config.ConfigManager;

final class BankValueHighlighterConfigMigration
{
	private static final String MIGRATED_KEY = "tradeMasterThresholdMigrated";
	private static final int DEFAULT_THRESHOLD = 100_000;

	private BankValueHighlighterConfigMigration()
	{
	}

	static void migrate(ConfigManager manager)
	{
		if (Boolean.parseBoolean(manager.getConfiguration(BankValueHighlighterConfig.GROUP, MIGRATED_KEY)))
		{
			return;
		}

		final Integer current = readThreshold(manager.getConfiguration(
			BankValueHighlighterConfig.GROUP, BankValueHighlighterConfig.MINIMUM_STACK_VALUE_KEY));
		Integer previous = readThreshold(manager.getConfiguration("tradeMaster", "highValueBankThreshold"));
		if (previous == null)
		{
			previous = readThreshold(manager.getConfiguration("quickWorldHopDialog", "highValueBankThreshold"));
		}
		if ((current == null || current == DEFAULT_THRESHOLD) && previous != null)
		{
			manager.setConfiguration(BankValueHighlighterConfig.GROUP,
				BankValueHighlighterConfig.MINIMUM_STACK_VALUE_KEY, previous);
		}
		manager.setConfiguration(BankValueHighlighterConfig.GROUP, MIGRATED_KEY, true);
	}

	private static Integer readThreshold(String value)
	{
		try
		{
			final int threshold = Integer.parseInt(value);
			return threshold < 0 ? null : threshold;
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}
}
