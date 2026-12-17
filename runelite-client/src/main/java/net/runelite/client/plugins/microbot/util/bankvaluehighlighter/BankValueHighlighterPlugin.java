/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import javax.inject.Inject;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.overlay.OverlayManager;

@PluginDescriptor(
	name = "Bank Value Highlighter",
	description = "高亮银行及可选银行侧背包中的高价值物品堆，显示总价值，并支持物品过滤",
	tags = {"bank", "value", "highlight", "银行", "价值", "高亮"},
	enabledByDefault = true
)
public class BankValueHighlighterPlugin extends Plugin
{
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private BankValueHighlighterOverlay overlay;
	@Inject
	private BankValueHighlighterTotalOverlay totalOverlay;
	@Inject
	private BankValueHighlighterBankValue bankValue;
	@Inject
	private ConfigManager configManager;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ItemManager itemManager;
	@Inject
	private BankValueHighlighterConfig config;
	@Inject
	private BankValueHighlighterItemFilter itemFilter;
	@Inject
	private BankValueHighlighterCandidateCollector candidateCollector;
	@Inject
	private BankValueHighlighterFilterResolver filterResolver;
	@Inject
	private BankValueHighlighterSharedConfigStore sharedConfigStore;
	@Inject
	private ScheduledExecutorService executor;

	private volatile boolean running;
	private volatile long session;
	private final AtomicLong configurationVersion = new AtomicLong();
	private boolean applyingSharedConfig;
	private boolean refreshQueued;
	private boolean bankSyncPending;
	private long bankOpenSequence;
	private BankValueHighlighterDialog dialog; // EDT only
	private BankValueHighlighterFilterManagerDialog filterManagerDialog; // EDT only

	@Provides
	BankValueHighlighterConfig provideConfig(ConfigManager manager)
	{
		return manager.getConfig(BankValueHighlighterConfig.class);
	}

	@Override
	protected void startUp()
	{
		final long activeSession = ++session;
		BankValueHighlighterConfigMigration.migrate(configManager);
		running = true;
		overlayManager.add(overlay);
		overlayManager.add(totalOverlay);
		clientThread.invoke(() ->
		{
			if (isActive(activeSession))
			{
				bankValue.reset();
				refreshQueued = false;
				bankSyncPending = false;
				itemFilter.update(config.filteredItems());
				if (bankValue.isBankOpen())
				{
					beginBankSync(activeSession);
				}
			}
		});
	}

	@Override
	protected void shutDown()
	{
		running = false;
		final long inactiveSession = ++session;
		overlayManager.remove(overlay);
		overlayManager.remove(totalOverlay);
		clientThread.invoke(() ->
		{
			if (!running && session == inactiveSession)
			{
				bankValue.reset();
			}
		});
		SwingUtilities.invokeLater(() ->
		{
			if (dialog != null)
			{
				dialog.dispose();
				dialog = null;
			}
			if (filterManagerDialog != null)
			{
				filterManagerDialog.dispose();
				filterManagerDialog = null;
			}
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!running || !BankValueHighlighterConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		final long activeSession = session;
		if (isSharedConfigKey(event.getKey()))
		{
			configurationVersion.incrementAndGet();
			if (!applyingSharedConfig)
			{
				writeSharedConfig(activeSession, snapshotConfig());
			}
		}
		if (!applyingSharedConfig && (BankValueHighlighterConfig.FILTERED_ITEMS_KEY.equals(event.getKey())
			|| BankValueHighlighterConfig.MINIMUM_STACK_VALUE_KEY.equals(event.getKey())))
		{
			refreshFilter(activeSession);
		}
		else if (BankValueHighlighterConfig.MANAGE_FILTERED_ITEMS_KEY.equals(event.getKey()))
		{
			requestFilterManager(activeSession);
		}
		else if (BankValueHighlighterConfig.SELECT_FILTERED_ITEMS_KEY.equals(event.getKey()))
		{
			requestCandidates(activeSession);
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (running && event.getGroupId() == InterfaceID.BANKMAIN)
		{
			beginBankSync(session);
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (running && event.getGroupId() == InterfaceID.BANKMAIN)
		{
			cancelPendingRefresh();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (running && (event.getContainerId() == InventoryID.BANK.getId()
			|| event.getContainerId() == InventoryID.INVENTORY.getId()))
		{
			refreshBankValue(session);
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (!running)
		{
			return;
		}
		if (event.getGameState() != GameState.LOGGED_IN)
		{
			cancelPendingRefresh();
		}
		if (event.getGameState() == GameState.LOGIN_SCREEN
			|| event.getGameState() == GameState.LOGIN_SCREEN_AUTHENTICATOR
			|| event.getGameState() == GameState.STARTING)
		{
			bankValue.reset();
		}
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		if (running)
		{
			cancelPendingRefresh();
			bankValue.reset();
		}
	}

	private void refreshBankValue(long activeSession)
	{
		clientThread.invoke(() ->
		{
			if (!isActive(activeSession) || bankSyncPending || refreshQueued || !bankValue.isBankOpen())
			{
				return;
			}
			refreshQueued = true;
			final long opening = bankOpenSequence;
			// Depositing/withdrawing changes both containers. Merge their events before
			// taking one snapshot, and never schedule another task from this callback.
			clientThread.invokeAtTickEnd(() ->
			{
				if (!isActive(activeSession) || bankOpenSequence != opening)
				{
					return;
				}
				refreshQueued = false;
				if (!bankSyncPending)
				{
					bankValue.refresh();
				}
			});
		});
	}

	private void cancelPendingRefresh()
	{
		++bankOpenSequence;
		bankSyncPending = false;
		refreshQueued = false;
		bankValue.invalidate();
	}

	private void beginBankSync(long activeSession)
	{
		++bankOpenSequence;
		bankSyncPending = true;
		refreshQueued = false;
		bankValue.invalidate();
		syncSharedConfig(activeSession, bankOpenSequence);
	}

	private boolean isActive(long activeSession)
	{
		return running && session == activeSession;
	}

	private static boolean isSharedConfigKey(String key)
	{
		return BankValueHighlighterConfig.MINIMUM_STACK_VALUE_KEY.equals(key)
			|| BankValueHighlighterConfig.HIGHLIGHT_BANK_INVENTORY_KEY.equals(key)
			|| BankValueHighlighterConfig.FILTERED_ITEMS_KEY.equals(key);
	}

	private BankValueHighlighterSharedConfig snapshotConfig()
	{
		return new BankValueHighlighterSharedConfig(config.minimumStackValue(),
			config.highlightBankInventory(), config.filteredItems());
	}

	private void writeSharedConfig(long activeSession, BankValueHighlighterSharedConfig snapshot)
	{
		final long writeVersion = configurationVersion.get();
		executor.execute(() ->
		{
			if (isActive(activeSession) && configurationVersion.get() == writeVersion)
			{
				sharedConfigStore.write(snapshot);
			}
		});
	}

	private void syncSharedConfig(long activeSession, long opening)
	{
		final long requestedVersion = configurationVersion.get();
		final BankValueHighlighterSharedConfig localSnapshot = snapshotConfig();
		executor.execute(() ->
		{
			if (!isActive(activeSession))
			{
				return;
			}
			final Optional<BankValueHighlighterSharedConfig> shared = sharedConfigStore.read();
			if (!shared.isPresent() && isActive(activeSession)
				&& configurationVersion.get() == requestedVersion)
			{
				sharedConfigStore.write(localSnapshot);
			}
			clientThread.invoke(() ->
			{
				if (!isActive(activeSession) || bankOpenSequence != opening)
				{
					return;
				}
				shared.ifPresent(value -> applySharedConfig(activeSession, requestedVersion, value));
				bankSyncPending = false;
				refreshBankValue(activeSession);
			});
		});
	}

	private void applySharedConfig(long activeSession, long requestedVersion,
		BankValueHighlighterSharedConfig shared)
	{
		if (!isActive(activeSession) || configurationVersion.get() != requestedVersion)
		{
			return;
		}
		applyingSharedConfig = true;
		try
		{
			setConfigurationIfChanged(BankValueHighlighterConfig.MINIMUM_STACK_VALUE_KEY,
				config.minimumStackValue(), shared.getMinimumStackValue());
			setConfigurationIfChanged(BankValueHighlighterConfig.HIGHLIGHT_BANK_INVENTORY_KEY,
				config.highlightBankInventory(), shared.isHighlightBankInventory());
			setConfigurationIfChanged(BankValueHighlighterConfig.FILTERED_ITEMS_KEY,
				config.filteredItems(), shared.getFilteredItems());
			itemFilter.update(shared.getFilteredItems());
			bankValue.invalidate();
		}
		finally
		{
			applyingSharedConfig = false;
		}
	}

	private void setConfigurationIfChanged(String key, Object currentValue, Object newValue)
	{
		if (!java.util.Objects.equals(currentValue, newValue))
		{
			configManager.setConfiguration(BankValueHighlighterConfig.GROUP, key, newValue);
		}
	}

	private void refreshFilter(long activeSession)
	{
		clientThread.invoke(() ->
		{
			if (isActive(activeSession))
			{
				itemFilter.update(config.filteredItems());
				bankValue.invalidate();
				refreshBankValue(activeSession);
			}
		});
	}

	private void requestCandidates(long activeSession)
	{
		clientThread.invoke(() ->
		{
			if (!isActive(activeSession))
			{
				return;
			}
			itemFilter.update(config.filteredItems());
			final BankValueHighlighterCandidateSnapshot snapshot = candidateCollector.collect();
			SwingUtilities.invokeLater(() -> showCandidates(activeSession, snapshot));
		});
	}

	private void requestFilterManager(long activeSession)
	{
		clientThread.invoke(() ->
		{
			if (!isActive(activeSession))
			{
				return;
			}
			final List<BankValueHighlighterFilteredItem> items =
				filterResolver.resolveAll(config.filteredItems());
			SwingUtilities.invokeLater(() -> showFilterManager(activeSession, items));
		});
	}

	private void showFilterManager(long activeSession,
		List<BankValueHighlighterFilteredItem> items)
	{
		if (!isActive(activeSession))
		{
			return;
		}
		if (filterManagerDialog != null)
		{
			filterManagerDialog.dispose();
		}
		filterManagerDialog = new BankValueHighlighterFilterManagerDialog(ClientUI.getFrame(), items,
			input -> resolveManualFilter(activeSession, input),
			updated -> saveManagedFilters(activeSession, updated));
		filterManagerDialog.setVisible(true);
	}

	private void resolveManualFilter(long activeSession, String input)
	{
		clientThread.invoke(() ->
		{
			if (!isActive(activeSession))
			{
				return;
			}
			final BankValueHighlighterFilterResolver.Resolution result = filterResolver.resolve(input);
			SwingUtilities.invokeLater(() ->
			{
				if (isActive(activeSession) && filterManagerDialog != null
					&& filterManagerDialog.isDisplayable())
				{
					filterManagerDialog.completeAdd(result);
				}
			});
		});
	}

	private void saveManagedFilters(long activeSession,
		List<BankValueHighlighterFilteredItem> items)
	{
		clientThread.invoke(() ->
		{
			if (isActive(activeSession))
			{
				saveFilteredItems(filterResolver.format(items));
			}
		});
	}

	private void showCandidates(long activeSession, BankValueHighlighterCandidateSnapshot snapshot)
	{
		if (!isActive(activeSession))
		{
			return;
		}
		if (!snapshot.isBankOpen())
		{
			JOptionPane.showMessageDialog(ClientUI.getFrame(), "请先打开银行。",
				"选择过滤物品", JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		final List<BankValueHighlighterCandidate> candidates = snapshot.getCandidates();
		if (candidates.isEmpty())
		{
			JOptionPane.showMessageDialog(ClientUI.getFrame(), "当前银行和背包中没有符合高亮条件的物品。",
				"选择过滤物品", JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		if (dialog != null)
		{
			dialog.dispose();
		}
		dialog = new BankValueHighlighterDialog(ClientUI.getFrame(), itemManager, candidates,
			selected -> saveSelection(activeSession, candidates, selected),
			() -> requestCandidates(activeSession));
		dialog.setVisible(true);
	}

	private void saveSelection(long activeSession, List<BankValueHighlighterCandidate> candidates,
		Set<Integer> selected)
	{
		clientThread.invoke(() ->
		{
			if (!isActive(activeSession))
			{
				return;
			}
			final List<BankValueHighlighterFilteredItem> merged =
				new ArrayList<>(filterResolver.resolveAll(config.filteredItems()));
			for (BankValueHighlighterCandidate candidate : candidates)
			{
				if (selected.contains(candidate.getCanonicalId()))
				{
					merged.add(new BankValueHighlighterFilteredItem(candidate.getCanonicalId(),
						candidate.getDisplayItemId(), candidate.getName()));
				}
			}
			saveFilteredItems(filterResolver.format(merged));
		});
	}

	private void saveFilteredItems(String value)
	{
		configManager.setConfiguration(BankValueHighlighterConfig.GROUP,
			BankValueHighlighterConfig.FILTERED_ITEMS_KEY, value);
	}
}
