/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package net.runelite.client.plugins.offeraallfirst;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(OfferAllFirstConfig.GROUP)
public interface OfferAllFirstConfig extends Config
{
	String GROUP = "offeraallfirst";
	String ONLY_IN_TRADE_KEY = "onlyInTrade";
	String CUSTOM_DEPOSIT_AMOUNTS_KEY = "customDepositAmounts";

	@ConfigItem(
		keyName = ONLY_IN_TRADE_KEY,
		name = "仅交易界面生效",
		description = "开启后，只有在交易（Trade）界面打开时才会把 Offer All 移到菜单顶部；关闭后，只要右键菜单中出现 Offer All 就会置顶",
		position = 1
	)
	default boolean onlyInTrade()
	{
		return false;
	}

	@ConfigItem(
		keyName = CUSTOM_DEPOSIT_AMOUNTS_KEY,
		name = "自定义存入数量",
		description = "在银行里右键背包物品时，额外添加的存入选项，用逗号分隔多个数量。<br>例如填入 150000,500000，会生成 Deposit-150000 与 Deposit-500000 两个选项。<br>留空则不添加任何自定义选项。",
		position = 2
	)
	default String customDepositAmounts()
	{
		return "";
	}
}
