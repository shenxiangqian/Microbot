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

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.ComponentID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.ScriptInterruptedException;
import net.runelite.client.plugins.microbot.util.Global;
import net.runelite.client.plugins.microbot.util.keyboard.Rs2Keyboard;
import net.runelite.client.plugins.microbot.util.widget.Rs2Widget;
import net.runelite.client.util.Text;

/**
 * 两个功能的合并插件：
 * <ul>
 *     <li>把右键菜单里的 Offer All 选项移到菜单最顶部（交易时快速点选）；</li>
 *     <li>在银行里右键背包物品时，额外生成 Deposit-N 这样的自定义存入数量选项。</li>
 * </ul>
 */
@Slf4j
@PluginDescriptor(
	name = "Offer All First",
	description = "把 Offer All 移到右键菜单最顶部，并支持在银行添加自定义 Deposit-N 存入选项",
	tags = {"trade", "menu", "inventory", "bank"},
	enabledByDefault = true
)
public class OfferAllFirstPlugin extends Plugin
{
	private static final String OFFER_ALL_OPTION = "offerall";
	private static final String DEPOSIT_OPTION_PREFIX = "deposit";
	private static final int BANK_INVENTORY_DEPOSIT_X_IDENTIFIER = 7;

	private final AtomicBoolean depositInProgress = new AtomicBoolean();
	private ExecutorService depositExecutor;

	@Inject
	private Client client;

	@Inject
	private OfferAllFirstConfig config;

	@Inject
	private OfferAllFirstConfigSync configSync;

	@Provides
	OfferAllFirstConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(OfferAllFirstConfig.class);
	}

	@Override
	protected void startUp()
	{
		ExecutorService executor = depositExecutor;
		if (executor == null || executor.isShutdown())
		{
			depositExecutor = Executors.newSingleThreadExecutor(new ThreadFactoryBuilder()
				.setDaemon(true)
				.setNameFormat("offer-all-first-deposit-%d")
				.build());
		}
		configSync.start();
	}

	@Override
	protected void shutDown()
	{
		configSync.stop();
		ExecutorService executor = depositExecutor;
		depositExecutor = null;
		depositInProgress.set(false);

		if (executor != null)
		{
			executor.shutdownNow();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		configSync.onConfigChanged(event);
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		configSync.onProfileChanged();
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		final int group = event.getGroupId();
		if (group == InterfaceID.BANKMAIN || group == InterfaceID.TRADEMAIN
			|| group == InterfaceID.TRADECONFIRM)
		{
			configSync.requestSync();
		}
	}

	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		// 菜单已经打开时不会被重建，此时再交换会让顺序反复横跳
		if (client.isMenuOpen())
		{
			return;
		}

		Menu menu = client.getMenu();
		addCustomDepositEntries(menu, menu.getMenuEntries());

		if (shouldMoveOfferAll())
		{
			// createMenuEntry 会替换菜单数组，因此注入后必须重新读取，
			// 否则写回旧数组会丢掉刚创建的 Deposit-N。
			MenuEntry[] entries = menu.getMenuEntries();
			int offerAllIndex = findOfferAllIndex(entries);
			if (offerAllIndex >= 0 && offerAllIndex != entries.length - 1)
			{
				moveToTop(entries, offerAllIndex);
				menu.setMenuEntries(entries);
			}
		}
	}

	private boolean shouldMoveOfferAll()
	{
		return !config.onlyInTrade() || isTradeInterfaceOpen();
	}

	/**
	 * 客户端的菜单数组是自底向上排列的，数组末尾的条目对应菜单最顶部，
	 * 所以把目标条目移到末尾即可让它排在所有选项之前。
	 */
	private static void moveToTop(MenuEntry[] entries, int index)
	{
		MenuEntry offerAllEntry = entries[index];

		for (int current = index; current < entries.length - 1; current++)
		{
			entries[current] = entries[current + 1];
		}

		entries[entries.length - 1] = offerAllEntry;
	}

	private static int findOfferAllIndex(MenuEntry[] entries)
	{
		for (int index = 0; index < entries.length; index++)
		{
			if (OFFER_ALL_OPTION.equals(normalizeOption(entries[index].getOption())))
			{
				return index;
			}
		}

		return -1;
	}

	/**
	 * 在银行背包物品的右键菜单里追加 Deposit-N 自定义存入选项。
	 * <p>
	 * 只处理条目挂在银行背包物品容器上的场景，
	 * 这样就不会影响存钱罐、箱子等其他界面的同名选项。
	 */
	private void addCustomDepositEntries(Menu menu, MenuEntry[] entries)
	{
		List<Integer> amounts = configuredAmounts();
		if (amounts.isEmpty())
		{
			return;
		}

		// 找到背包物品的 Deposit-1 作为插入锚点。
		int anchorIndex = -1;
		for (int index = 0; index < entries.length; index++)
		{
			MenuEntry entry = entries[index];
			if (!"deposit1".equals(normalizeOption(entry.getOption())))
			{
				continue;
			}

			if (isBankInventoryEntry(entry))
			{
				anchorIndex = index;
				break;
			}
		}

		if (anchorIndex < 0)
		{
			return;
		}

		MenuEntry anchor = entries[anchorIndex];
		MenuEntry depositXEntry = findDepositXEntry(entries, anchor);
		String actionTarget = depositXEntry != null ? depositXEntry.getTarget() : anchor.getTarget();
		int actionIdentifier = depositXEntry != null
			? depositXEntry.getIdentifier()
			: BANK_INVENTORY_DEPOSIT_X_IDENTIFIER;

		// 已经存在同名选项时不再重复注入。这里也会识别游戏根据当前 X
		// 自动生成的 Deposit-N，因此当前原生数量不会出现重复菜单项。
		Set<String> existingOptions = new LinkedHashSet<>();
		for (MenuEntry entry : entries)
		{
			if (!isSameBankItem(entry, anchor))
			{
				continue;
			}

			String option = normalizeOption(entry.getOption());
			if (option.startsWith(DEPOSIT_OPTION_PREFIX))
			{
				existingOptions.add(option);
			}
		}

		// 数组自底向上，锚点索引越小越靠下；这里从锚点往下（更靠底部）插入，
		// 让自定义选项紧跟在原有 Deposit 选项之后出现
		int insertIndex = anchorIndex;
		for (int amount : amounts)
		{
			String option = DEPOSIT_OPTION_PREFIX + amount;
			if (existingOptions.contains(option))
			{
				continue;
			}

			existingOptions.add(option);

			menu.createMenuEntry(insertIndex)
				.setOption("Deposit-" + amount)
				.setTarget(actionTarget)
				.setType(MenuAction.CC_OP)
				.setIdentifier(actionIdentifier)
				.setParam0(anchor.getParam0())
				.setParam1(anchor.getParam1())
				.setItemId(anchor.getItemId())
				.onClick(e -> queueCustomDepositInput(amount));

			insertIndex++;
		}
	}

	private static MenuEntry findDepositXEntry(MenuEntry[] entries, MenuEntry anchor)
	{
		for (MenuEntry entry : entries)
		{
			if (isSameBankItem(entry, anchor)
				&& "depositx".equals(normalizeOption(entry.getOption())))
			{
				return entry;
			}
		}

		return null;
	}

	private static boolean isSameBankItem(MenuEntry entry, MenuEntry anchor)
	{
		return isBankInventoryEntry(entry)
			&& entry.getParam0() == anchor.getParam0();
	}

	private void queueCustomDepositInput(int amount)
	{
		if (amount <= 0 || !depositInProgress.compareAndSet(false, true))
		{
			return;
		}

		ExecutorService executor = depositExecutor;
		if (executor == null || executor.isShutdown())
		{
			depositInProgress.set(false);
			return;
		}

		try
		{
			executor.submit(() ->
			{
				try
				{
					enterCustomDepositAmount(amount);
				}
				finally
				{
					depositInProgress.set(false);
				}
			});
		}
		catch (RejectedExecutionException ex)
		{
			depositInProgress.set(false);
		}
	}

	/**
	 * 自定义菜单本身复制了原生 Deposit-X 的 CC_OP，所以用户点击菜单时
	 * 已经打开数量输入状态。后台线程只负责填写数量，不再重新操作物品。
	 * <p>
	 * Enter 会同时提交数量并完成本次存入，之后不能再执行一次 Deposit-N。
	 */
	private void enterCustomDepositAmount(int amount)
	{
		try
		{
			boolean foundEnterAmount = Global.sleepUntil(
				() -> Rs2Widget.isWidgetVisible(162, 44), 5000);
			if (!foundEnterAmount)
			{
				log.debug("Custom deposit input for {} did not open", amount);
				return;
			}

			Rs2Keyboard.typeString(String.valueOf(amount));
			Rs2Keyboard.enter();

			if (!Global.sleepUntil(
				() -> Microbot.getVarbitValue(VarbitID.BANK_REQUESTEDQUANTITY) == amount, 2400))
			{
				log.debug("Custom deposit amount {} was not confirmed", amount);
			}
		}
		catch (ScriptInterruptedException ex)
		{
			Thread.currentThread().interrupt();
		}
		catch (RuntimeException ex)
		{
			log.debug("Custom deposit input for {} failed", amount, ex);
		}
	}

	/**
	 * 判断条目是否挂在银行界面里的背包物品容器上。
	 */
	static boolean isBankInventoryEntry(MenuEntry entry)
	{
		MenuAction type = entry.getType();
		return (type == MenuAction.CC_OP || type == MenuAction.CC_OP_LOW_PRIORITY)
			&& entry.getParam1() == ComponentID.BANK_INVENTORY_ITEM_CONTAINER;
	}

	/**
	 * 读取配置里逗号分隔的自定义数量，忽略非法值与重复项，保持填写顺序。
	 */
	private List<Integer> configuredAmounts()
	{
		String raw = config.customDepositAmounts();
		if (raw == null || raw.trim().isEmpty())
		{
			return List.of();
		}

		List<Integer> amounts = new ArrayList<>();
		Set<Integer> seen = new LinkedHashSet<>();

		for (String part : raw.split(","))
		{
			String value = part.trim();
			if (value.isEmpty())
			{
				continue;
			}

			int amount;
			try
			{
				amount = Integer.parseInt(value);
			}
			catch (NumberFormatException ex)
			{
				log.debug("Ignoring invalid custom deposit amount: {}", value);
				continue;
			}

			if (amount <= 0 || !seen.add(amount))
			{
				continue;
			}

			amounts.add(amount);
		}

		return amounts;
	}

	/**
	 * 去掉颜色标签与空白字符，并忽略空格与连字符，
	 * 使 "Offer All"、"offer-all" 等写法都能被识别。
	 */
	private static String normalizeOption(String option)
	{
		if (option == null)
		{
			return "";
		}

		return Text.removeTags(option)
			.toLowerCase(Locale.ROOT)
			.replace(" ", "")
			.replace("-", "");
	}

	private boolean isTradeInterfaceOpen()
	{
		return isInterfaceOpen(InterfaceID.TRADECONFIRM)
			|| isInterfaceOpen(InterfaceID.TRADEMAIN)
			|| isInterfaceOpen(InterfaceID.TRADESIDE);
	}

	private boolean isInterfaceOpen(int interfaceId)
	{
		Widget widget = client.getWidget(interfaceId, 0);
		return widget != null && !widget.isHidden();
	}
}
