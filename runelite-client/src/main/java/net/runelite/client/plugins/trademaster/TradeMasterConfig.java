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
		name = "换线前存仓",
		description = "换线前将背包物品存入附近银行，并等待银行界面完全关闭",
		position = 0
	)
	default boolean depositInventoryBeforeHop()
	{
		return false;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "worldHopRetryCount",
		name = "换线失败重试次数",
		description = "首次换线失败后额外重试的次数；设为 0 则不重试",
		position = 1
	)
	default int worldHopRetryCount()
	{
		return 3;
	}

	@Range(min = 1)
	@ConfigItem(
		keyName = "worldHopRetryIntervalSeconds",
		name = "换线重试间隔（秒）",
		description = "每次换线失败后等待多少秒再重试",
		position = 2
	)
	default int worldHopRetryIntervalSeconds()
	{
		return 2;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = HIGH_VALUE_THRESHOLD_KEY,
		name = "银行统计阈值",
		description = "通过悬浮窗设置，仅用于自动交易大师的银行价值统计",
		hidden = true,
		position = 3
	)
	default int highValueBankThreshold()
	{
		return 100_000;
	}
}
