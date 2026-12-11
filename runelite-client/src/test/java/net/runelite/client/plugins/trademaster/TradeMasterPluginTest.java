/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.WorldService;
import net.runelite.http.api.worlds.World;
import net.runelite.http.api.worlds.WorldRegion;
import net.runelite.http.api.worlds.WorldResult;
import net.runelite.http.api.worlds.WorldType;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TradeMasterPluginTest
{
	private TradeMasterPlugin plugin;
	private Client client;
	private TradeMasterConfig config;
	private ClientThread clientThread;
	private net.runelite.api.World target;
	private AtomicBoolean hopInProgress;
	private AtomicLong operation;
	private AtomicLong clock;

	@Before
	public void setUp() throws Exception
	{
		plugin = new TradeMasterPlugin();
		client = mock(Client.class);
		config = mock(TradeMasterConfig.class);
		clientThread = mock(ClientThread.class);
		target = mock(net.runelite.api.World.class);
		setField("client", client);
		setField("config", config);
		setField("clientThread", clientThread);
		setField("session", 1L);
		setField("shuttingDown", false);
		setField("tradeController", new TradeMasterTradeController(client, name -> null));
		hopInProgress = (AtomicBoolean) getField("hopInProgress");
		operation = (AtomicLong) getField("hopOperation");
		clock = new AtomicLong();
		setField("nanoTime", (LongSupplier) clock::get);
		hopInProgress.set(true);
		operation.set(1);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getWorld()).thenReturn(301);
		when(client.createWorld()).thenReturn(target);
		doAnswer(invocation ->
		{
			invocation.getArgument(0, Runnable.class).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
	}

	@Test
	public void waitsForStableBankClosureThenVisibleWorldSwitcher() throws Exception
	{
		setField("worldWaitingForBankClose", world());
		Widget bank = mock(Widget.class);
		when(client.getWidget(InterfaceID.Bankmain.UNIVERSE)).thenReturn(bank);
		plugin.onGameTick(new GameTick());
		verify(client, never()).openWorldHopper();
		when(bank.isHidden()).thenReturn(true);
		plugin.onGameTick(new GameTick());
		assertNull(getField("pendingWorld"));
		plugin.onGameTick(new GameTick());
		verify(client, never()).hopToWorld(any());

		plugin.onGameTick(new GameTick());
		verify(client).openWorldHopper();
		verify(client, never()).hopToWorld(any());
		Widget buttons = mock(Widget.class);
		when(client.getWidget(InterfaceID.Worldswitcher.BUTTONS)).thenReturn(buttons);
		plugin.onGameTick(new GameTick());
		verify(client).hopToWorld(target);
		assertTrue(hopInProgress.get());
		when(client.getWorld()).thenReturn(302);
		plugin.onClientTick(new ClientTick());
		assertFalse(hopInProgress.get());
	}

	@Test
	public void bankReopeningResetsStableClosureCount() throws Exception
	{
		setField("worldWaitingForBankClose", world());
		Widget bank = mock(Widget.class);
		when(client.getWidget(InterfaceID.Bankmain.UNIVERSE)).thenReturn(bank);
		when(bank.isHidden()).thenReturn(true);
		plugin.onGameTick(new GameTick());
		when(bank.isHidden()).thenReturn(false);
		plugin.onGameTick(new GameTick());
		when(bank.isHidden()).thenReturn(true);
		plugin.onGameTick(new GameTick());
		assertNull(getField("pendingWorld"));
		plugin.onGameTick(new GameTick());
		verify(client).createWorld();
	}

	@Test
	public void bankCloseTimeoutCancelsHopAndWorker() throws Exception
	{
		setField("worldWaitingForBankClose", world());
		Future<?> task = mock(Future.class);
		setField("bankingTask", task);
		when(client.getWidget(InterfaceID.Bankmain.UNIVERSE)).thenReturn(mock(Widget.class));
		for (int i = 0; i < 13; i++)
		{
			plugin.onGameTick(new GameTick());
		}
		assertFalse(hopInProgress.get());
		verify(task).cancel(true);
		verify(client, never()).hopToWorld(any());
	}

	@Test
	public void manualTradeCancelsPendingHopEvenWithAutomationDisabled() throws Exception
	{
		setField("pendingWorld", target);
		when(client.getWidget(InterfaceID.Trademain.ACCEPT)).thenReturn(mock(Widget.class));
		plugin.onGameTick(new GameTick());
		assertFalse(hopInProgress.get());
		verify(client, never()).hopToWorld(any());
	}

	@Test
	public void switcherFailureDoesNotLoopForever() throws Exception
	{
		setField("pendingWorld", target);
		for (int i = 0; i < 6; i++)
		{
			plugin.onGameTick(new GameTick());
		}
		verify(client, times(3)).openWorldHopper();
		verify(client, never()).hopToWorld(any());
		assertFalse(hopInProgress.get());
	}

	@Test
	public void staleOperationCannotQueueOrCancelNewHop() throws Exception
	{
		operation.set(2);
		invoke("queueWorldHop", new Class<?>[] {long.class, long.class, World.class}, 1L, 1L, world());
		verify(client, never()).createWorld();
		invoke("failHop", new Class<?>[] {long.class, long.class, String.class}, 1L, 1L, "old failure");
		assertTrue(hopInProgress.get());
	}

	@Test
	public void stoppedSessionCannotQueueHop() throws Exception
	{
		setField("shuttingDown", true);
		invoke("queueWorldHop", new Class<?>[] {long.class, long.class, World.class}, 1L, 1L, world());
		verify(client, never()).createWorld();
	}

	@Test
	public void retryConfigurationDefaultsToThreeRetriesTwoSecondsApart()
	{
		TradeMasterConfig defaults = new TradeMasterConfig() { };
		assertEquals(3, defaults.worldHopRetryCount());
		assertEquals(2, defaults.worldHopRetryIntervalSeconds());
	}

	@Test
	public void retriesSameWorldOnlyAfterConfiguredInterval() throws Exception
	{
		enableRetries(3, 2);
		queueHop();
		for (int i = 0; i < 4; i++)
		{
			plugin.onGameTick(new GameTick());
		}
		assertTrue(hopInProgress.get());
		assertTrue((boolean) getField("hopRetryPending"));
		assertEquals(1, getField("hopRetries"));
		assertNull(getField("pendingWorld"));
		verify(client, times(3)).openWorldHopper();

		clock.set(TimeUnit.SECONDS.toNanos(2) - 1);
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		clock.incrementAndGet();
		plugin.onClientTick(new ClientTick());
		plugin.onClientTick(new ClientTick());
		assertFalse((boolean) getField("hopRetryPending"));
		verify(client, times(2)).createWorld();
		verify(target, times(2)).setId(302);
		verify(client, never()).hopToWorld(any());
	}

	@Test
	public void stopsAfterInitialAttemptAndThreeRetries() throws Exception
	{
		enableRetries(3, 2);
		TradeMasterDialog dialog = attachDialog();
		queueHop();
		Widget buttons = mock(Widget.class);
		when(client.getWidget(InterfaceID.Worldswitcher.BUTTONS)).thenReturn(buttons);
		doThrow(new IllegalStateException()).when(client).hopToWorld(target);
		for (int attempt = 0; attempt < 4; attempt++)
		{
			plugin.onGameTick(new GameTick());
			if (attempt < 3)
			{
				assertTrue(hopInProgress.get());
				assertEquals(attempt + 1, getField("hopRetries"));
				clock.addAndGet(TimeUnit.SECONDS.toNanos(2));
				plugin.onClientTick(new ClientTick());
			}
		}
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		clock.addAndGet(TimeUnit.MINUTES.toNanos(1));
		plugin.onClientTick(new ClientTick());
		plugin.onGameTick(new GameTick());
		verify(client, times(4)).hopToWorld(target);
		SwingUtilities.invokeAndWait(() -> { });
		verify(dialog).showProgress("Failed to submit the world hop. Retrying in 2 seconds (1/3).");
		verify(dialog).showError("World hop failed after 3 retries: Failed to submit the world hop.");
	}

	@Test
	public void customRetryCountAndIntervalAreHonored() throws Exception
	{
		enableRetries(1, 5);
		queueHop();
		Widget buttons = mock(Widget.class);
		when(client.getWidget(InterfaceID.Worldswitcher.BUTTONS)).thenReturn(buttons);
		doThrow(new IllegalStateException()).when(client).hopToWorld(target);
		plugin.onGameTick(new GameTick());
		clock.set(TimeUnit.SECONDS.toNanos(5) - 1);
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		clock.incrementAndGet();
		plugin.onClientTick(new ClientTick());
		plugin.onGameTick(new GameTick());
		assertFalse(hopInProgress.get());
		verify(client, times(2)).hopToWorld(target);
	}

	@Test
	public void zeroRetriesEndsRequestAfterFirstFailure() throws Exception
	{
		enableRetries(0, 2);
		queueHop();
		invoke("retryHop", new Class<?>[] {long.class, long.class, String.class},
			1L, operation.get(), "failure");
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		clock.set(TimeUnit.SECONDS.toNanos(10));
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
	}

	@Test
	public void nativeHopTimeoutWaitsBeforeRetrying() throws Exception
	{
		enableRetries(3, 2);
		queueHop();
		when(client.getWidget(InterfaceID.Worldswitcher.BUTTONS)).thenReturn(mock(Widget.class));
		plugin.onGameTick(new GameTick());
		clock.set(TimeUnit.SECONDS.toNanos(30) - 1);
		plugin.onClientTick(new ClientTick());
		assertFalse((boolean) getField("hopRetryPending"));
		clock.incrementAndGet();
		plugin.onClientTick(new ClientTick());
		assertTrue((boolean) getField("hopRetryPending"));
		clock.set(TimeUnit.SECONDS.toNanos(32) - 1);
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		clock.incrementAndGet();
		plugin.onClientTick(new ClientTick());
		plugin.onGameTick(new GameTick());
		verify(client, times(2)).hopToWorld(target);
	}

	@Test
	public void lateSuccessCancelsScheduledRetry() throws Exception
	{
		enableRetries(3, 2);
		TradeMasterDialog dialog = attachDialog();
		scheduleRetry();
		when(client.getWorld()).thenReturn(302);
		plugin.onClientTick(new ClientTick());
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		SwingUtilities.invokeAndWait(() -> { });
		verify(dialog).hopFinished("Switched to world 302.");
	}

	@Test
	public void manualTradeCancelsScheduledRetry() throws Exception
	{
		enableRetries(3, 2);
		scheduleRetry();
		when(client.getWidget(InterfaceID.Trademain.ACCEPT)).thenReturn(mock(Widget.class));
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		verify(client, times(1)).createWorld();
	}

	@Test
	public void shutdownPreventsScheduledRetry() throws Exception
	{
		enableRetries(3, 2);
		scheduleRetry();
		plugin.shutDown();
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		plugin.onGameTick(new GameTick());
		assertFalse(hopInProgress.get());
		verify(client, times(1)).createWorld();
		verify(client, never()).hopToWorld(any());
	}

	@Test
	public void returningToLoginScreenCancelsScheduledRetry() throws Exception
	{
		enableRetries(3, 2);
		scheduleRetry();
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		GameStateChanged event = new GameStateChanged();
		event.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(event);
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		verify(client, never()).changeWorld(any());
	}

	@Test
	public void duplicateFailureFromOldAttemptDoesNotConsumeAnotherRetry() throws Exception
	{
		enableRetries(3, 2);
		long failedOperation = operation.get();
		scheduleRetry();
		clock.set(TimeUnit.SECONDS.toNanos(1));
		invoke("retryHop", new Class<?>[] {long.class, long.class, String.class},
			1L, failedOperation, "duplicate");
		assertEquals(1, getField("hopRetries"));
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		verify(client, times(2)).createWorld();
	}

	@Test
	public void failedWorldLookupIsQueriedAgainAfterRetryDelay() throws Exception
	{
		enableRetries(3, 2);
		TradeMasterDialog dialog = attachDialog();
		WorldService worldService = mock(WorldService.class);
		setField("worldService", worldService);
		setField("requestedWorldId", 302);
		WorldResult result = mock(WorldResult.class);
		when(result.findWorld(302)).thenReturn(world());
		when(worldService.getWorlds()).thenReturn(result);
		CompletableFuture<Void> accepted = new CompletableFuture<>();
		doAnswer(invocation ->
		{
			accepted.complete(null);
			return null;
		}).when(dialog).hopAccepted(eq(302), anyString());
		invoke("handleWorldLookup",
			new Class<?>[] {long.class, long.class, int.class, WorldResult.class, Throwable.class},
			1L, operation.get(), 302, null, new IllegalStateException());
		clock.set(TimeUnit.SECONDS.toNanos(2) - 1);
		plugin.onClientTick(new ClientTick());
		verify(worldService, never()).getWorlds();
		clock.incrementAndGet();
		plugin.onClientTick(new ClientTick());
		accepted.get(5, TimeUnit.SECONDS);
		verify(worldService).getWorlds();
		verify(target).setId(302);
		assertTrue(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
	}

	@Test
	public void retryRunsBankingStepBeforeQueueingWorldHop() throws Exception
	{
		enableRetries(3, 2);
		when(config.depositInventoryBeforeHop()).thenReturn(true);
		ExecutorService executor = mock(ExecutorService.class);
		setField("bankingExecutor", executor);
		scheduleRetry();
		clock.set(TimeUnit.SECONDS.toNanos(2));
		plugin.onClientTick(new ClientTick());
		verify(executor).submit(any(Runnable.class));
		assertNull(getField("pendingWorld"));
		verify(client, times(1)).createWorld();
		verify(client, never()).openWorldHopper();
		verify(client, never()).hopToWorld(any());
	}

	@Test
	public void rejectingSpecialWorldClearsRetryState() throws Exception
	{
		enableRetries(3, 2);
		TradeMasterDialog dialog = attachDialog();
		scheduleRetry();
		World specialWorld = world();
		specialWorld.getTypes().add(WorldType.PVP);
		WorldResult result = mock(WorldResult.class);
		when(result.findWorld(302)).thenReturn(specialWorld);
		invoke("handleWorldLookup",
			new Class<?>[] {long.class, long.class, int.class, WorldResult.class, Throwable.class},
			1L, operation.get(), 302, result, null);
		assertFalse(hopInProgress.get());
		assertFalse((boolean) getField("hopRetryPending"));
		assertEquals(0, getField("hopRetries"));
		clock.set(TimeUnit.SECONDS.toNanos(2));
		when(client.getWorld()).thenReturn(302);
		plugin.onClientTick(new ClientTick());
		verify(client, times(1)).createWorld();
		SwingUtilities.invokeAndWait(() -> { });
		verify(dialog).cancelSubmission();
		verify(dialog, never()).hopFinished(anyString());
	}

	@Test
	public void bankChangesAndThresholdUpdatesRecalculateUsingLongTotals() throws Exception
	{
		TradeMasterDialog dialog = mock(TradeMasterDialog.class);
		when(dialog.isDisplayable()).thenReturn(true);
		setField("dialog", dialog);
		ItemManager itemManager = mock(ItemManager.class);
		setField("itemManager", itemManager);
		when(itemManager.getItemPrice(1)).thenReturn(50000L);
		when(itemManager.getItemPrice(2)).thenReturn(1500000000L);
		when(config.highValueBankThreshold()).thenReturn(100000);
		ItemContainer bank = mock(ItemContainer.class);
		when(bank.getItems()).thenReturn(new Item[] {new Item(1, 2), new Item(2, 2), new Item(-1, 0)});
		plugin.onItemContainerChanged(new ItemContainerChanged(InventoryID.BANK.getId(), bank));
		SwingUtilities.invokeAndWait(() -> { });
		verify(dialog).updateBankValue(3000100000L, 2, 100000);

		when(config.highValueBankThreshold()).thenReturn(200000);
		ConfigChanged event = new ConfigChanged();
		event.setGroup(TradeMasterConfig.GROUP);
		event.setKey(TradeMasterConfig.HIGH_VALUE_THRESHOLD_KEY);
		plugin.onConfigChanged(event);
		SwingUtilities.invokeAndWait(() -> { });
		verify(dialog).updateBankValue(3000000000L, 1, 200000);
		verify(dialog).updateThreshold(200000);
	}

	private void enableRetries(int count, int interval)
	{
		when(config.worldHopRetryCount()).thenReturn(count);
		when(config.worldHopRetryIntervalSeconds()).thenReturn(interval);
	}

	private void queueHop() throws Exception
	{
		World world = world();
		setField("hopWorld", world);
		setField("requestedWorldId", world.getId());
		invoke("queueWorldHop", new Class<?>[] {long.class, long.class, World.class},
			1L, operation.get(), world);
	}

	private void scheduleRetry() throws Exception
	{
		queueHop();
		invoke("retryHop", new Class<?>[] {long.class, long.class, String.class},
			1L, operation.get(), "failure");
	}

	private TradeMasterDialog attachDialog() throws Exception
	{
		TradeMasterDialog dialog = mock(TradeMasterDialog.class);
		when(dialog.isDisplayable()).thenReturn(true);
		setField("dialog", dialog);
		return dialog;
	}

	private World world()
	{
		return World.builder().id(302).types(EnumSet.noneOf(WorldType.class))
			.region(WorldRegion.UNITED_STATES_OF_AMERICA).address("test").players(1).build();
	}

	private Object getField(String name) throws Exception
	{
		Field field = TradeMasterPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(plugin);
	}

	private void setField(String name, Object value) throws Exception
	{
		Field field = TradeMasterPlugin.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(plugin, value);
	}

	private void invoke(String name, Class<?>[] types, Object... args) throws Exception
	{
		Method method = TradeMasterPlugin.class.getDeclaredMethod(name, types);
		method.setAccessible(true);
		method.invoke(plugin, args);
	}
}
