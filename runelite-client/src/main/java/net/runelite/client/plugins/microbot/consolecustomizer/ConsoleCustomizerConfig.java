/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(ConsoleCustomizerConfig.GROUP)
public interface ConsoleCustomizerConfig extends Config
{
	String GROUP = "consolecustomizer";
	String DEFAULT_FILTER_KEYWORDS = "[WebWalk]\n[Walker]\nFailed to load exit portal config";

	@ConfigItem(
		keyName = "showLogLevel",
		name = "显示日志等级",
		description = "在内嵌日志框中显示 INFO、WARN、ERROR 等日志等级",
		position = 0
	)
	default boolean showLogLevel()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showLoggerName",
		name = "显示日志类名",
		description = "在内嵌日志框中显示产生日志的类名",
		position = 1
	)
	default boolean showLoggerName()
	{
		return false;
	}

	@ConfigItem(
		keyName = "filterEnabled",
		name = "启用关键词过滤",
		description = "仅在内嵌日志框隐藏命中关键词的完整日志事件，修改后对新日志生效",
		position = 2
	)
	default boolean filterEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "filterKeywords",
		name = "过滤关键词",
		description = "每行一个关键词，忽略空行和首尾空格；留空时使用默认关键词；正文或异常堆栈包含任意关键词就隐藏整条日志，不使用正则表达式",
		position = 3
	)
	default String filterKeywords()
	{
		return DEFAULT_FILTER_KEYWORDS;
	}

	@ConfigItem(
		keyName = "filterCaseSensitive",
		name = "区分大小写",
		description = "开启后按原样区分关键词的大小写，默认忽略大小写",
		position = 4
	)
	default boolean filterCaseSensitive()
	{
		return false;
	}
}
