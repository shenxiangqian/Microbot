/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import net.runelite.client.config.ConfigManager;

final class TradeMasterConfigMigration
{
	private static final String MIGRATED_KEY = "legacySettingsMigrated";
	private static final String LEGACY_HOP_GROUP = "quickWorldHopDialog";

	private TradeMasterConfigMigration()
	{
	}

	static void migrate(ConfigManager manager)
	{
		if (Boolean.parseBoolean(manager.getConfiguration(TradeMasterConfig.GROUP, MIGRATED_KEY)))
		{
			return;
		}

		// RuneLite writes config defaults before startUp, so the migration needs its own marker.
		final Integer current = readThreshold(manager.getConfiguration(
			TradeMasterConfig.GROUP, TradeMasterConfig.HIGH_VALUE_THRESHOLD_KEY));
		final Integer threshold = readThreshold(manager.getConfiguration(
			LEGACY_HOP_GROUP, "highValueBankThreshold"));
		if (current == null || current == 100_000)
		{
			manager.setConfiguration(TradeMasterConfig.GROUP, TradeMasterConfig.HIGH_VALUE_THRESHOLD_KEY,
				threshold == null ? 100_000 : threshold);
		}

		if (Boolean.parseBoolean(manager.getConfiguration(LEGACY_HOP_GROUP, "depositInventoryBeforeHop")))
		{
			manager.setConfiguration(TradeMasterConfig.GROUP, "depositInventoryBeforeHop", true);
		}
		manager.setConfiguration(TradeMasterConfig.GROUP, MIGRATED_KEY, true);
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
