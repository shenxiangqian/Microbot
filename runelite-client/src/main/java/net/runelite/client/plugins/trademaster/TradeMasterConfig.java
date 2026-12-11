/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(TradeMasterConfig.GROUP)
public interface TradeMasterConfig extends Config
{
	String GROUP = "tradeMaster";
	String HIGH_VALUE_THRESHOLD_KEY = "highValueBankThreshold";

	@ConfigItem(
		keyName = "depositInventoryBeforeHop",
		name = "Deposit inventory before hop",
		description = "Deposit all inventory items at a nearby bank before hopping and wait for the bank interface to close",
		position = 0
	)
	default boolean depositInventoryBeforeHop()
	{
		return false;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "worldHopRetryCount",
		name = "World hop retry count",
		description = "Number of additional attempts after the first world hop failure; set to 0 to disable retries",
		position = 1
	)
	default int worldHopRetryCount()
	{
		return 3;
	}

	@Range(min = 1)
	@ConfigItem(
		keyName = "worldHopRetryIntervalSeconds",
		name = "World hop retry interval",
		description = "Seconds to wait before retrying a failed world hop",
		position = 2
	)
	default int worldHopRetryIntervalSeconds()
	{
		return 2;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = HIGH_VALUE_THRESHOLD_KEY,
		name = "Bank value threshold",
		description = "Set from the Trade Master window and used only for bank value statistics",
		hidden = true,
		position = 3
	)
	default int highValueBankThreshold()
	{
		return 100_000;
	}
}
