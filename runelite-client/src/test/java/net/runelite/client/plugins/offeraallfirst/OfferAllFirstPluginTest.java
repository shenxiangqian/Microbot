/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.offeraallfirst;

import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.ComponentID;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class OfferAllFirstPluginTest
{
	@Mock
	private Client client;

	@Mock
	private Menu menu;

	@Mock
	private OfferAllFirstConfig config;

	@Mock
	private OfferAllFirstConfigSync configSync;

	private OfferAllFirstPlugin plugin;

	@Before
	public void setUp()
	{
		plugin = new OfferAllFirstPlugin();
		setField("client", client);
		setField("config", config);
		setField("configSync", configSync);

		when(client.isMenuOpen()).thenReturn(false);
		when(client.getMenu()).thenReturn(menu);
		when(config.onlyInTrade()).thenReturn(false);
	}

	@Test
	public void bankAndTradeScreensRequestSharedConfiguration()
	{
		WidgetLoaded event = new WidgetLoaded();
		event.setGroupId(InterfaceID.BANKMAIN);
		plugin.onWidgetLoaded(event);
		event.setGroupId(InterfaceID.TRADEMAIN);
		plugin.onWidgetLoaded(event);
		event.setGroupId(InterfaceID.TRADECONFIRM);
		plugin.onWidgetLoaded(event);
		event.setGroupId(-1);
		plugin.onWidgetLoaded(event);

		verify(configSync, times(3)).requestSync();
	}

	@Test
	public void forwardsSettingAndProfileChangesToSyncService()
	{
		ConfigChanged changed = new ConfigChanged();
		changed.setGroup(OfferAllFirstConfig.GROUP);
		changed.setKey(OfferAllFirstConfig.CUSTOM_DEPOSIT_AMOUNTS_KEY);
		changed.setNewValue("150000,500000");
		plugin.onConfigChanged(changed);
		plugin.onProfileChanged(new ProfileChanged());

		verify(configSync).onConfigChanged(changed);
		verify(configSync).onProfileChanged();
	}

	@Test
	public void lifecycleStartsAndStopsConfigurationSync()
	{
		try
		{
			plugin.startUp();
			verify(configSync).start();
		}
		finally
		{
			plugin.shutDown();
		}
		verify(configSync).stop();
	}

	@Test
	public void bankInventoryEntryUsesExactBankComponent()
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getType()).thenReturn(MenuAction.CC_OP);
		when(entry.getParam1()).thenReturn(ComponentID.BANK_INVENTORY_ITEM_CONTAINER);
		assertTrue(OfferAllFirstPlugin.isBankInventoryEntry(entry));

		when(entry.getParam1()).thenReturn(0);
		assertFalse(OfferAllFirstPlugin.isBankInventoryEntry(entry));

		when(entry.getType()).thenReturn(MenuAction.RUNELITE);
		when(entry.getParam1()).thenReturn(ComponentID.BANK_INVENTORY_ITEM_CONTAINER);
		assertFalse(OfferAllFirstPlugin.isBankInventoryEntry(entry));

		when(entry.getType()).thenReturn(MenuAction.CC_OP_LOW_PRIORITY);
		assertTrue(OfferAllFirstPlugin.isBankInventoryEntry(entry));
	}

	@Test
	public void createsDepositEntryWhenNativeDepositXIsNotListed()
	{
		MenuEntry anchor = bankEntry("Deposit-1", 4151, "Abyssal whip", 1, 3);
		MenuEntry custom = mock(MenuEntry.class, RETURNS_SELF);

		when(config.customDepositAmounts()).thenReturn("150000");
		when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{anchor});
		when(menu.createMenuEntry(0)).thenReturn(custom);

		plugin.onPostMenuSort(new PostMenuSort());

		verify(custom).setOption("Deposit-150000");
		verify(custom).setType(MenuAction.CC_OP);
		verify(custom).setIdentifier(7);
		verify(custom).setParam0(3);
		verify(custom).setParam1(ComponentID.BANK_INVENTORY_ITEM_CONTAINER);
		verify(custom).setItemId(4151);
	}

	@Test
	public void createsNativeBackedDepositEntriesWithoutWritingBackStaleArray()
	{
		MenuEntry depositX = bankEntry("Deposit-X", 4151,
			"<col=ff9040>Abyssal whip</col>", 7, 3);
		MenuEntry anchor = bankEntry("Deposit-1", 4151,
			"<col=ff9040>Abyssal whip</col>", 1, 3);
		MenuEntry custom150000 = mock(MenuEntry.class, RETURNS_SELF);
		MenuEntry custom500000 = mock(MenuEntry.class, RETURNS_SELF);
		MenuEntry[] entries = {depositX, anchor};

		when(config.customDepositAmounts()).thenReturn("150000, 500000");
		when(menu.getMenuEntries()).thenReturn(entries);
		when(menu.createMenuEntry(1)).thenReturn(custom150000);
		when(menu.createMenuEntry(2)).thenReturn(custom500000);

		plugin.onPostMenuSort(new PostMenuSort());

		verify(custom150000).setOption("Deposit-150000");
		verify(custom150000).setType(MenuAction.CC_OP);
		verify(custom150000).setIdentifier(7);
		verify(custom150000).setParam0(3);
		verify(custom150000).setParam1(ComponentID.BANK_INVENTORY_ITEM_CONTAINER);
		verify(custom150000).setItemId(4151);
		verify(custom150000).onClick(any(Consumer.class));
		verify(custom500000).setOption("Deposit-500000");
		verify(custom500000).setType(MenuAction.CC_OP);
		verify(menu, never()).setMenuEntries(any(MenuEntry[].class));
	}

	@Test
	public void skipsExistingNormalizedCustomAmount()
	{
		MenuEntry existing = bankEntry("Deposit-150000", 4151, "Abyssal whip", 6, 3);
		MenuEntry depositX = bankEntry("Deposit-X", 4151, "Abyssal whip", 7, 3);
		MenuEntry anchor = bankEntry("Deposit-1", 4151, "Abyssal whip", 1, 3);
		MenuEntry custom500000 = mock(MenuEntry.class, RETURNS_SELF);

		when(config.customDepositAmounts()).thenReturn("150000,500000,150000");
		when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{existing, depositX, anchor});
		when(menu.createMenuEntry(anyInt())).thenReturn(custom500000);

		plugin.onPostMenuSort(new PostMenuSort());

		verify(menu, times(1)).createMenuEntry(anyInt());
		verify(custom500000).setOption("Deposit-500000");
	}

	@Test
	public void offerAllReorderUsesEntriesReadAfterInjection()
	{
		MenuEntry depositX = bankEntry("Deposit-X", 4151, "Abyssal whip", 7, 3);
		MenuEntry anchor = bankEntry("Deposit-1", 4151, "Abyssal whip", 1, 3);
		MenuEntry offerAll = mock(MenuEntry.class);
		when(offerAll.getOption()).thenReturn("Offer All");
		MenuEntry custom = mock(MenuEntry.class, RETURNS_SELF);

		MenuEntry[] beforeInjection = {offerAll, depositX, anchor};
		MenuEntry[] afterInjection = {offerAll, depositX, custom, anchor};
		when(config.customDepositAmounts()).thenReturn("150000");
		when(menu.getMenuEntries()).thenReturn(beforeInjection, afterInjection);
		when(menu.createMenuEntry(2)).thenReturn(custom);

		plugin.onPostMenuSort(new PostMenuSort());

		ArgumentCaptor<MenuEntry[]> entriesCaptor = ArgumentCaptor.forClass(MenuEntry[].class);
		verify(menu).setMenuEntries(entriesCaptor.capture());
		assertArrayEquals(new MenuEntry[]{depositX, custom, anchor, offerAll}, entriesCaptor.getValue());
	}

	private MenuEntry bankEntry(String option, int itemId, String target, int identifier, int slot)
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getOption()).thenReturn(option);
		when(entry.getType()).thenReturn(MenuAction.CC_OP);
		when(entry.getIdentifier()).thenReturn(identifier);
		when(entry.getParam0()).thenReturn(slot);
		when(entry.getParam1()).thenReturn(ComponentID.BANK_INVENTORY_ITEM_CONTAINER);
		when(entry.getItemId()).thenReturn(itemId);
		when(entry.getTarget()).thenReturn(target);
		return entry;
	}

	private void setField(String name, Object value)
	{
		try
		{
			java.lang.reflect.Field field = OfferAllFirstPlugin.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(plugin, value);
		}
		catch (ReflectiveOperationException ex)
		{
			throw new AssertionError(ex);
		}
	}
}
