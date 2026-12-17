/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigButton;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(BankValueHighlighterConfig.GROUP)
public interface BankValueHighlighterConfig extends Config
{
	String GROUP = "bankValueHighlighter";
	String MINIMUM_STACK_VALUE_KEY = "minimumStackValue";
	String HIGHLIGHT_BANK_INVENTORY_KEY = "highlightBankInventory";
	String FILTERED_ITEMS_KEY = "filteredItems";
	String MANAGE_FILTERED_ITEMS_KEY = "manageFilteredItems";
	String SELECT_FILTERED_ITEMS_KEY = "selectFilteredItems";

	@Range(min = 0)
	@ConfigItem(
		keyName = MINIMUM_STACK_VALUE_KEY,
		name = "最低堆叠总价值",
		description = "高亮 GE 市场价乘以银行堆叠数量大于等于此值的物品",
		position = 0
	)
	default int minimumStackValue()
	{
		return 100_000;
	}

	@ConfigItem(
		keyName = HIGHLIGHT_BANK_INVENTORY_KEY,
		name = "高亮银行界面背包",
		description = "打开银行时，同时高亮背包中达到最低堆叠总价值的物品",
		position = 1
	)
	default boolean highlightBankInventory()
	{
		return true;
	}

	@ConfigItem(
		keyName = FILTERED_ITEMS_KEY,
		name = "已过滤物品",
		description = "当前不会被高亮的物品列表",
		//readOnly = true,
		position = 2
	)
	default String filteredItems()
	{
		return "";
	}

	@ConfigItem(
		keyName = MANAGE_FILTERED_ITEMS_KEY,
		name = "手动添加或删除",
		description = "输入精确物品名称或 ID，校验成功后加入过滤列表",
		position = 3
	)
	default ConfigButton manageFilteredItems()
	{
		return new ConfigButton();
	}

	@ConfigItem(
		keyName = SELECT_FILTERED_ITEMS_KEY,
		name = "从银行选择物品",
		description = "从当前银行和银行界面背包中选择符合高亮条件的物品",
		position = 4
	)
	default ConfigButton selectFilteredItems()
	{
		return new ConfigButton();
	}

	@ConfigItem(
		keyName = "showBankValuePanel",
		name = "显示银行总金额",
		description = "在聊天输入框上显示符合高亮条件的银行物品总金额；可使用 RuneLite 面板拖动快捷键调整位置",
		position = 5
	)
	default boolean showBankValuePanel()
	{
		return false;
	}

	@ConfigItem(
		keyName = "keepBankValuePanelVisible",
		name = "银行关闭后继续显示",
		description = "关闭银行后继续显示最近一次统计的总金额",
		position = 6
	)
	default boolean keepBankValuePanelVisible()
	{
		return false;
	}
}
