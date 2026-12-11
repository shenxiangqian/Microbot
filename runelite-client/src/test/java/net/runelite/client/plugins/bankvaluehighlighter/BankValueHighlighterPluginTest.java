/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.bankvaluehighlighter;

import java.lang.reflect.Field;
import java.util.concurrent.ScheduledExecutorService;
import javax.swing.SwingUtilities;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BankValueHighlighterPluginTest
{
	@Test
	public void isEnabledByDefaultWithOneHundredThousandThreshold()
	{
		PluginDescriptor descriptor = BankValueHighlighterPlugin.class.getAnnotation(PluginDescriptor.class);
		assertTrue(descriptor.enabledByDefault());
		BankValueHighlighterConfig defaults = new BankValueHighlighterConfig() { };
		assertEquals(100000, defaults.minimumStackValue());
		assertTrue(defaults.highlightBankInventory());
		assertTrue(defaults.showBankValuePanel());
		assertTrue(defaults.keepBankValuePanelVisible());
		assertEquals("", defaults.filteredItems());
		assertTrue(defaults.manageFilteredItems() != null);
		assertTrue(defaults.selectFilteredItems() != null);
	}

	@Test
	public void lifecycleOwnsOverlay() throws Exception
	{
		BankValueHighlighterPlugin plugin = new BankValueHighlighterPlugin();
		OverlayManager overlayManager = mock(OverlayManager.class);
		BankValueHighlighterOverlay overlay = mock(BankValueHighlighterOverlay.class);
		BankValueHighlighterTotalOverlay totalOverlay = mock(BankValueHighlighterTotalOverlay.class);
		BankValueHighlighterBankValue bankValue = mock(BankValueHighlighterBankValue.class);
		ConfigManager configManager = mock(ConfigManager.class);
		ClientThread clientThread = mock(ClientThread.class);
		ItemManager itemManager = mock(ItemManager.class);
		BankValueHighlighterConfig config = mock(BankValueHighlighterConfig.class);
		BankValueHighlighterItemFilter itemFilter = mock(BankValueHighlighterItemFilter.class);
		BankValueHighlighterCandidateCollector collector = mock(BankValueHighlighterCandidateCollector.class);
		BankValueHighlighterFilterResolver resolver = mock(BankValueHighlighterFilterResolver.class);
		BankValueHighlighterSharedConfigStore sharedConfigStore =
			mock(BankValueHighlighterSharedConfigStore.class);
		ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
		when(config.filteredItems()).thenReturn("Test item");
		when(config.minimumStackValue()).thenReturn(100000);
		when(config.highlightBankInventory()).thenReturn(true);
		doAnswer(invocation ->
		{
			invocation.getArgument(0, Runnable.class).run();
			return null;
		}).when(clientThread).invoke(org.mockito.ArgumentMatchers.any(Runnable.class));
		doAnswer(invocation ->
		{
			invocation.getArgument(0, Runnable.class).run();
			return null;
		}).when(executor).execute(org.mockito.ArgumentMatchers.any(Runnable.class));
		setField(plugin, "overlayManager", overlayManager);
		setField(plugin, "overlay", overlay);
		setField(plugin, "totalOverlay", totalOverlay);
		setField(plugin, "bankValue", bankValue);
		setField(plugin, "configManager", configManager);
		setField(plugin, "clientThread", clientThread);
		setField(plugin, "itemManager", itemManager);
		setField(plugin, "config", config);
		setField(plugin, "itemFilter", itemFilter);
		setField(plugin, "candidateCollector", collector);
		setField(plugin, "filterResolver", resolver);
		setField(plugin, "sharedConfigStore", sharedConfigStore);
		setField(plugin, "executor", executor);
		plugin.startUp();
		verify(overlayManager).add(overlay);
		verify(overlayManager).add(totalOverlay);
		verify(itemFilter).update("Test item");

		when(config.filteredItems()).thenReturn("Updated item");
		ConfigChanged changed = new ConfigChanged();
		changed.setGroup(BankValueHighlighterConfig.GROUP);
		changed.setKey(BankValueHighlighterConfig.FILTERED_ITEMS_KEY);
		plugin.onConfigChanged(changed);
		verify(itemFilter).update("Updated item");

		plugin.shutDown();
		SwingUtilities.invokeAndWait(() -> { });
		verify(overlayManager).remove(overlay);
		verify(overlayManager).remove(totalOverlay);
	}

	@Test
	public void updatesOnlyBankContainerAndStopsAfterShutdown() throws Exception
	{
		BankValueHighlighterPlugin plugin = new BankValueHighlighterPlugin();
		BankValueHighlighterBankValue bankValue = mock(BankValueHighlighterBankValue.class);
		setField(plugin, "running", true);
		setField(plugin, "bankValue", bankValue);
		ItemContainer bank = mock(ItemContainer.class);
		ItemContainer inventory = mock(ItemContainer.class);

		plugin.onGameTick(new GameTick());
		plugin.onItemContainerChanged(new ItemContainerChanged(InventoryID.BANK.getId(), bank));
		plugin.onItemContainerChanged(new ItemContainerChanged(InventoryID.INVENTORY.getId(), inventory));
		setField(plugin, "running", false);
		plugin.onGameTick(new GameTick());
		plugin.onItemContainerChanged(new ItemContainerChanged(InventoryID.BANK.getId(), bank));

		verify(bankValue).refresh();
		verify(bankValue).refresh(bank);
		verify(bankValue, never()).refresh(inventory);
	}

	@Test
	public void clearsAccountDataOnLogoutAndProfileChangeButNotWorldHop() throws Exception
	{
		BankValueHighlighterPlugin plugin = new BankValueHighlighterPlugin();
		BankValueHighlighterBankValue bankValue = mock(BankValueHighlighterBankValue.class);
		setField(plugin, "running", true);
		setField(plugin, "bankValue", bankValue);
		GameStateChanged changed = new GameStateChanged();
		changed.setGameState(GameState.HOPPING);
		plugin.onGameStateChanged(changed);
		verify(bankValue, never()).reset();

		changed.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(changed);
		plugin.onRuneScapeProfileChanged(new RuneScapeProfileChanged("old", "new"));
		verify(bankValue, times(2)).reset();
	}

	private static void setField(BankValueHighlighterPlugin plugin, String name, Object value) throws Exception
	{
		Field field = BankValueHighlighterPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}
}
