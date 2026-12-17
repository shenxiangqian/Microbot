/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.WorldService;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginInstantiationException;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.api.player.models.Rs2PlayerModel;
import net.runelite.client.plugins.microbot.util.bank.Rs2Bank;
import net.runelite.client.plugins.microbot.util.inventory.Rs2Inventory;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.util.WorldUtil;
import net.runelite.http.api.worlds.World;
import net.runelite.http.api.worlds.WorldResult;

@PluginDescriptor(
	name = "Trade Master",
	description = "Automatically handles trades, world hopping, optional pre-hop banking, and bank value statistics",
	tags = {"trade", "bank", "world", "hop"},
	enabledByDefault = false
)
@Slf4j
public class TradeMasterPlugin extends Plugin
{
	private static final int DISPLAY_SWITCHER_MAX_ATTEMPTS = 3;
	private static final int BANK_CLOSE_STABLE_TICKS = 2;
	private static final int BANK_CLOSE_MAX_WAIT_TICKS = 12;
	private static final Set<String> ORDINARY_WORLD_TYPES = Set.of("MEMBERS", "SKILL_TOTAL");

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private WorldService worldService;
	@Inject
	private ItemManager itemManager;
	@Inject
	private PluginManager pluginManager;
	@Inject
	private ConfigManager configManager;
	@Inject
	private TradeMasterConfig config;
	private final AtomicBoolean hopInProgress = new AtomicBoolean();
	private final AtomicLong hopOperation = new AtomicLong();
	private List<BankStack> latestBankSnapshot = Collections.emptyList();
	private boolean bankSnapshotKnown;
	private TradeMasterDialog dialog; // EDT only
	private volatile TradeMasterTradeController tradeController;
	private volatile ExecutorService bankingExecutor;
	private volatile Future<?> bankingTask;
	private volatile long session;
	private volatile boolean shuttingDown = true;
	private net.runelite.api.World pendingWorld;
	private World worldWaitingForBankClose;
	private int displaySwitcherAttempts;
	private int bankCloseStableTicks;
	private int bankCloseWaitTicks;
	private int targetWorldId;
	private boolean hopSubmitted;
	private long hopDeadline;
	private World hopWorld;
	private int requestedWorldId;
	private int hopRetries;
	private boolean hopRetryPending;
	private long hopRetryDeadline;
	private LongSupplier nanoTime = System::nanoTime;
	private String lastTradeStatus;
	private boolean lastTradeBusy;

	@Override
	protected void startUp()
	{
		final long activeSession = ++session;
		shuttingDown = false;
		tradeController = null;
		TradeMasterConfigMigration.migrate(configManager);
		hopInProgress.set(false);
		bankingExecutor = Executors.newSingleThreadExecutor(task ->
		{
			final Thread thread = new Thread(task, "trade-master-banking");
			thread.setDaemon(true);
			return thread;
		});
		clientThread.invoke(() ->
		{
			if (isActive(activeSession))
			{
				clearHopState();
				latestBankSnapshot = Collections.emptyList();
				bankSnapshotKnown = false;
				lastTradeStatus = null;
				tradeController = new TradeMasterTradeController(client, this::findTradePlayer);
				refreshBankValueFromClient();
				SwingUtilities.invokeLater(() -> openDialog(activeSession));
			}
		});
	}

	@Override
	protected void shutDown()
	{
		shuttingDown = true;
		++session;
		hopInProgress.set(false);
		hopOperation.incrementAndGet();
		tradeController = null;
		final Future<?> task = bankingTask;
		bankingTask = null;
		if (task != null)
		{
			task.cancel(true);
		}
		final ExecutorService executor = bankingExecutor;
		bankingExecutor = null;
		if (executor != null)
		{
			executor.shutdownNow();
		}
		// Plugin lifecycle runs on the EDT; dispose before a new session opens its window.
		if (dialog != null)
		{
			dialog.dispose();
			dialog = null;
		}
	}

	@Provides
	TradeMasterConfig provideConfig(ConfigManager manager)
	{
		return manager.getConfig(TradeMasterConfig.class);
	}

	private boolean isActive(long activeSession)
	{
		return !shuttingDown && session == activeSession;
	}

	private boolean isHopActive(long activeSession, long operation)
	{
		return isActive(activeSession) && hopInProgress.get() && hopOperation.get() == operation;
	}

	private void openDialog(long activeSession)
	{
		if (!isActive(activeSession) || dialog != null)
		{
			return;
		}
		dialog = new TradeMasterDialog(ClientUI.getFrame(), config.highValueBankThreshold(),
			world -> lookupWorld(activeSession, world),
			threshold -> configManager.setConfiguration(TradeMasterConfig.GROUP,
				TradeMasterConfig.HIGH_VALUE_THRESHOLD_KEY, threshold),
			enabled -> clientThread.invoke(() ->
			{
				final TradeMasterTradeController controller = tradeController;
				if (isActive(activeSession) && controller != null)
				{
					controller.setEnabled(enabled);
					updateTradeStatus();
				}
			}), this::disablePluginFromDialog);
		dialog.showNextToOwner();
		clientThread.invoke(() ->
		{
			if (isActive(activeSession))
			{
				recalculateBankValue();
			}
		});
	}

	private Player findTradePlayer(String name)
	{
		final Rs2PlayerModel player = Microbot.getRs2PlayerCache().getStream()
			.filter(candidate -> TradeMasterTradeController.normalize(candidate.getName()).equals(name))
			.findFirst().orElse(null);
		return player == null ? null : player.getPlayer();
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		final TradeMasterTradeController controller = tradeController;
		if (!shuttingDown && controller != null)
		{
			controller.onChatMessage(event, hopInProgress.get() || bankVisible());
		}
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		final TradeMasterTradeController controller = tradeController;
		if (shuttingDown || controller == null)
		{
			return;
		}
		if (hopInProgress.get() && controller.isBusy())
		{
			failHop(session, hopOperation.get(), "Trade detected; world hop cancelled.");
		}
		final int destination = targetWorldId > 0 ? targetWorldId : requestedWorldId;
		if (hopInProgress.get() && (hopSubmitted || hopRetryPending || hopRetries > 0) && destination > 0
			&& client.getGameState() == GameState.LOGGED_IN && client.getWorld() == destination)
		{
			finishWorldHop(session, destination, "Switched to world " + destination + ".");
		}
		else if (hopSubmitted && nanoTime.getAsLong() - hopDeadline >= 0)
		{
			retryHop(session, hopOperation.get(), "World hop did not complete. Check the in-game message.");
		}
		if (hopInProgress.get() && hopRetryPending && nanoTime.getAsLong() - hopRetryDeadline >= 0)
		{
			hopRetryPending = false;
			if (hopWorld == null)
			{
				requestWorldLookup(session, hopOperation.get(), requestedWorldId);
			}
			else
			{
				prepareWorldHop(session, hopOperation.get(), hopWorld);
			}
		}
		controller.tick(hopInProgress.get() || bankVisible());
		updateTradeStatus();
	}

	private void updateTradeStatus()
	{
		final TradeMasterTradeController controller = tradeController;
		if (shuttingDown || controller == null)
		{
			return;
		}
		final String status = controller.status(hopInProgress.get() || bankVisible());
		final boolean busy = controller.isBusy();
		if (!status.equals(lastTradeStatus) || busy != lastTradeBusy)
		{
			lastTradeStatus = status;
			lastTradeBusy = busy;
			withDialog(session, window -> window.updateTradeStatus(status, busy));
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (!shuttingDown && event.getGameState() == GameState.LOGIN_SCREEN)
		{
			latestBankSnapshot = Collections.emptyList();
			bankSnapshotKnown = false;
			recalculateBankValue();
			if (hopInProgress.get())
			{
				failHop(session, hopOperation.get(), "Returned to the login screen; world hop ended.");
			}
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (shuttingDown || event.getContainerId() != InventoryID.BANK.getId()
			|| event.getItemContainer() == null)
		{
			return;
		}
		captureBankSnapshot(event.getItemContainer());
		recalculateBankValue();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (TradeMasterConfig.GROUP.equals(event.getGroup())
			&& TradeMasterConfig.HIGH_VALUE_THRESHOLD_KEY.equals(event.getKey()))
		{
			final long activeSession = session;
			clientThread.invoke(() ->
			{
				if (isActive(activeSession))
				{
					recalculateBankValue();
					withDialog(activeSession, window -> window.updateThreshold(config.highValueBankThreshold()));
				}
			});
		}
	}

	private void refreshBankValueFromClient()
	{
		final ItemContainer bank = client.getItemContainer(InventoryID.BANK);
		if (client.getGameState() == GameState.LOGGED_IN && bank != null)
		{
			captureBankSnapshot(bank);
		}
		recalculateBankValue();
	}

	private void captureBankSnapshot(ItemContainer bank)
	{
		final List<BankStack> snapshot = new ArrayList<>();
		for (Item item : bank.getItems())
		{
			if (item != null && item.getId() >= 0 && item.getQuantity() > 0)
			{
				snapshot.add(new BankStack(item.getId(), item.getQuantity()));
			}
		}
		latestBankSnapshot = snapshot;
		bankSnapshotKnown = true;
	}

	private void recalculateBankValue()
	{
		if (!bankSnapshotKnown)
		{
			withDialog(session, TradeMasterDialog::showBankValueUnavailable);
			return;
		}
		final int threshold = config.highValueBankThreshold();
		long totalValue = 0;
		int qualifyingStacks = 0;
		for (BankStack stack : latestBankSnapshot)
		{
			final long unitPrice = itemManager.getItemPrice(stack.itemId);
			final long stackValue = unitPrice * stack.quantity;
			if (unitPrice > 0 && stackValue >= threshold)
			{
				totalValue += stackValue;
				qualifyingStacks++;
			}
		}
		final long total = totalValue;
		final int count = qualifyingStacks;
		withDialog(session, window -> window.updateBankValue(total, count, threshold));
	}

	private void lookupWorld(long activeSession, int worldId)
	{
		if (!isActive(activeSession) || !hopInProgress.compareAndSet(false, true))
		{
			return;
		}
		final long operation = hopOperation.incrementAndGet();
		clientThread.invoke(() ->
		{
			if (isHopActive(activeSession, operation))
			{
				requestedWorldId = worldId;
				hopRetries = 0;
				hopWorld = null;
				requestWorldLookup(activeSession, operation, worldId);
			}
		});
	}

	private void requestWorldLookup(long activeSession, long operation, int worldId)
	{
		withDialog(activeSession, window -> window.showProgress("Looking up world " + worldId + "..."));
		CompletableFuture.supplyAsync(worldService::getWorlds).whenComplete((result, error) ->
			SwingUtilities.invokeLater(() -> handleWorldLookup(activeSession, operation, worldId, result, error)));
	}

	private void handleWorldLookup(long activeSession, long operation, int worldId, WorldResult result, Throwable error)
	{
		if (!isHopActive(activeSession, operation) || dialog == null)
		{
			return;
		}
		if (error != null || result == null)
		{
			retryHop(activeSession, operation, "Unable to load the world list.");
			return;
		}
		final World world = result.findWorld(worldId);
		if (world == null)
		{
			failHop(activeSession, operation, "World " + worldId + " does not exist.");
			return;
		}
		if (world.getPlayers() < 0)
		{
			retryHop(activeSession, operation, "World " + worldId + " is currently offline.");
			return;
		}
		final List<String> specialTypes = world.getTypes().stream().map(Enum::name)
			.filter(type -> !ORDINARY_WORLD_TYPES.contains(type)).sorted().collect(Collectors.toList());
		final boolean confirmed = specialTypes.isEmpty() || dialog.confirmSpecialWorld(worldId, specialTypes);
		// A modal confirmation runs a nested EDT loop, during which the plugin can be stopped.
		if (!isHopActive(activeSession, operation))
		{
			return;
		}
		if (!confirmed)
		{
			clientThread.invoke(() ->
			{
				if (isHopActive(activeSession, operation))
				{
					clearHopState();
					withDialog(activeSession, TradeMasterDialog::cancelSubmission);
				}
			});
			return;
		}
		clientThread.invoke(() ->
		{
			if (isHopActive(activeSession, operation))
			{
				hopWorld = world;
				prepareWorldHop(activeSession, operation, world);
			}
		});
	}

	private void prepareWorldHop(long activeSession, long operation, World world)
	{
		if (!validateWorldHop(activeSession, operation, world))
		{
			return;
		}
		if (!config.depositInventoryBeforeHop() || client.getGameState() == GameState.LOGIN_SCREEN)
		{
			queueWorldHop(activeSession, operation, world);
			return;
		}
		withDialog(activeSession, window -> window.showProgress("Checking inventory..."));
		final ExecutorService executor = bankingExecutor;
		try
		{
			if (executor == null || executor.isShutdown())
			{
				failHop(activeSession, operation, "Banking task unavailable. Restart the plugin.");
				return;
			}
			bankingTask = executor.submit(() -> bankInventoryThenHop(activeSession, operation, world));
		}
		catch (RejectedExecutionException ex)
		{
			failHop(activeSession, operation, "Banking task stopped. Try again.");
		}
	}

	private void bankInventoryThenHop(long activeSession, long operation, World world)
	{
		try
		{
			if (!isHopActive(activeSession, operation) || Thread.currentThread().isInterrupted())
			{
				return;
			}
			if (!Rs2Inventory.isEmpty())
			{
				withDialog(activeSession, window -> window.showProgress("Opening bank..."));
				if (!Rs2Bank.openBank() || !Rs2Bank.isOpen())
				{
					throw new IllegalStateException("No bank is available nearby.");
				}
				if (!isHopActive(activeSession, operation) || Thread.currentThread().isInterrupted())
				{
					return;
				}
				withDialog(activeSession, window -> window.showProgress("Depositing inventory..."));
				if (!Rs2Bank.depositAll() || !Rs2Inventory.isEmpty())
				{
					throw new IllegalStateException("Not all inventory items were deposited.");
				}
			}
			if (!isHopActive(activeSession, operation) || Thread.currentThread().isInterrupted())
			{
				return;
			}
			withDialog(activeSession, window -> window.showProgress("Closing bank..."));
			if (Rs2Bank.isOpen() && (!Rs2Bank.closeBank() || Rs2Bank.isOpen()))
			{
				throw new IllegalStateException("The bank could not be closed.");
			}
			clientThread.invoke(() ->
			{
				if (isHopActive(activeSession, operation))
				{
					worldWaitingForBankClose = world;
					bankCloseStableTicks = 0;
					bankCloseWaitTicks = 0;
					withDialog(activeSession, window -> window.showProgress("Waiting for the bank interface to close..."));
				}
			});
		}
		catch (RuntimeException ex)
		{
			if (isHopActive(activeSession, operation) && !Thread.currentThread().isInterrupted())
			{
				retryHop(activeSession, operation, ex.getMessage() == null ? "Banking failed." : ex.getMessage());
			}
		}
	}

	private boolean validateWorldHop(long activeSession, long operation, World world)
	{
		if (!isHopActive(activeSession, operation))
		{
			return false;
		}
		final GameState state = client.getGameState();
		if (state != GameState.LOGGED_IN && state != GameState.LOGIN_SCREEN)
		{
			retryHop(activeSession, operation, "Wait for login to complete or return to the login screen before hopping.");
			return false;
		}
		final TradeMasterTradeController controller = tradeController;
		if (controller != null && controller.isBusy())
		{
			failHop(activeSession, operation, "Complete or cancel the current trade before hopping.");
			return false;
		}
		if (client.getWorld() == world.getId())
		{
			if (hopRetries > 0)
			{
				finishWorldHop(activeSession, world.getId(), "Switched to world " + world.getId() + ".");
			}
			else
			{
				failHop(activeSession, operation, "Already on world " + world.getId() + ".");
			}
			return false;
		}
		return true;
	}

	private void queueWorldHop(long activeSession, long operation, World world)
	{
		if (!validateWorldHop(activeSession, operation, world))
		{
			return;
		}
		final net.runelite.api.World rsWorld = client.createWorld();
		rsWorld.setActivity(world.getActivity());
		rsWorld.setAddress(world.getAddress());
		rsWorld.setId(world.getId());
		rsWorld.setPlayerCount(world.getPlayers());
		rsWorld.setLocation(world.getRegion().getId());
		rsWorld.setTypes(WorldUtil.toWorldTypes(world.getTypes()));
		if (client.getGameState() == GameState.LOGIN_SCREEN)
		{
			client.changeWorld(rsWorld);
			finishWorldHop(activeSession, world.getId(), "Selected world " + world.getId() + ".");
			return;
		}
		pendingWorld = rsWorld;
		targetWorldId = world.getId();
		displaySwitcherAttempts = 0;
		withDialog(activeSession, window -> window.hopAccepted(world.getId(), "Switching to world " + world.getId() + "..."));
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (shuttingDown)
		{
			return;
		}
		if (worldWaitingForBankClose != null)
		{
			if (++bankCloseWaitTicks > BANK_CLOSE_MAX_WAIT_TICKS)
			{
				retryHop(session, hopOperation.get(), "The bank interface did not close completely.");
				return;
			}
			if (bankVisible())
			{
				bankCloseStableTicks = 0;
				return;
			}
			if (++bankCloseStableTicks >= BANK_CLOSE_STABLE_TICKS)
			{
				final World world = worldWaitingForBankClose;
				worldWaitingForBankClose = null;
				queueWorldHop(session, hopOperation.get(), world);
			}
			return;
		}
		if (pendingWorld == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		final TradeMasterTradeController controller = tradeController;
		if (controller != null && controller.isBusy())
		{
			failHop(session, hopOperation.get(), "Trade detected; world hop cancelled.");
			return;
		}
		final Widget buttons = client.getWidget(InterfaceID.Worldswitcher.BUTTONS);
		if (buttons == null || buttons.isHidden())
		{
			if (displaySwitcherAttempts++ >= DISPLAY_SWITCHER_MAX_ATTEMPTS)
			{
				retryHop(session, hopOperation.get(), "Unable to open the world switcher.");
				return;
			}
			try
			{
				client.openWorldHopper();
			}
			catch (RuntimeException ex)
			{
				retryHop(session, hopOperation.get(), "Failed to open the world switcher.");
			}
			return;
		}
		try
		{
			client.hopToWorld(pendingWorld);
			pendingWorld = null;
			hopSubmitted = true;
			hopDeadline = nanoTime.getAsLong() + TimeUnit.SECONDS.toNanos(30);
		}
		catch (RuntimeException ex)
		{
			retryHop(session, hopOperation.get(), "Failed to submit the world hop.");
		}
	}

	private boolean bankVisible()
	{
		return visible(InterfaceID.Bankmain.UNIVERSE) || visible(InterfaceID.Bankmain.ITEMS)
			|| visible(InterfaceID.BankpinKeypad.UNIVERSE);
	}

	private boolean visible(int component)
	{
		final Widget widget = client.getWidget(component);
		return widget != null && !widget.isHidden();
	}

	private void clearHopState()
	{
		hopInProgress.set(false);
		hopOperation.incrementAndGet();
		resetHopAttempt();
		hopWorld = null;
		requestedWorldId = 0;
		hopRetries = 0;
	}

	private void resetHopAttempt()
	{
		final Future<?> task = bankingTask;
		bankingTask = null;
		if (task != null)
		{
			task.cancel(true);
		}
		pendingWorld = null;
		worldWaitingForBankClose = null;
		displaySwitcherAttempts = 0;
		bankCloseStableTicks = 0;
		bankCloseWaitTicks = 0;
		targetWorldId = 0;
		hopSubmitted = false;
		hopDeadline = 0;
		hopRetryPending = false;
		hopRetryDeadline = 0;
	}

	private void finishWorldHop(long activeSession, int worldId, String message)
	{
		clearHopState();
		withDialog(activeSession, window ->
		{
			window.hopAccepted(worldId, "");
			window.hopFinished(message);
		});
	}

	private void retryHop(long activeSession, long operation, String message)
	{
		clientThread.invoke(() ->
		{
			if (!isHopActive(activeSession, operation))
			{
				return;
			}
			final int maxRetries = Math.max(0, config.worldHopRetryCount());
			if (hopRetries >= maxRetries)
			{
				failHop(activeSession, operation, hopRetries == 0 ? message
					: "World hop failed after " + hopRetries + " retries: " + message);
				return;
			}
			resetHopAttempt();
			// Invalidate all callbacks from the failed attempt while keeping the request busy.
			hopOperation.incrementAndGet();
			final int retry = ++hopRetries;
			final int interval = Math.max(1, config.worldHopRetryIntervalSeconds());
			hopRetryDeadline = nanoTime.getAsLong() + TimeUnit.SECONDS.toNanos(interval);
			hopRetryPending = true;
			withDialog(activeSession, window -> window.showProgress(message + " Retrying in " + interval
				+ " seconds (" + retry + "/" + maxRetries + ")."));
		});
	}

	private void failHop(long activeSession, long operation, String message)
	{
		clientThread.invoke(() ->
		{
			if (isHopActive(activeSession, operation))
			{
				clearHopState();
				withDialog(activeSession, window -> window.showError(message));
			}
		});
	}

	private void withDialog(long activeSession, Consumer<TradeMasterDialog> action)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (isActive(activeSession) && dialog != null && dialog.isDisplayable())
			{
				action.accept(dialog);
			}
		});
	}

	private void disablePluginFromDialog()
	{
		if (shuttingDown)
		{
			return;
		}
		try
		{
			pluginManager.setPluginEnabled(this, false);
			pluginManager.stopPlugin(this);
		}
		catch (PluginInstantiationException ex)
		{
			log.warn("Unable to stop Trade Master", ex);
			if (dialog != null)
			{
				dialog.showError("Unable to stop the plugin. Disable it from the plugin list.");
			}
		}
	}

	private static final class BankStack
	{
		private final int itemId;
		private final int quantity;

		private BankStack(int itemId, int quantity)
		{
			this.itemId = itemId;
			this.quantity = quantity;
		}
	}
}
