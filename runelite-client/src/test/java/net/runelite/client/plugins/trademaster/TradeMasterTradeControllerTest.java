/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.Player;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TradeMasterTradeControllerTest
{
	private Client client;
	private Player partner;
	private TradeMasterTradeController controller;
	private Widget firstAccept;
	private Widget firstStatus;
	private ItemContainer otherOffer;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		partner = mock(Player.class);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getPlayerOptions()).thenReturn(new String[] {"Follow", "Trade with"});
		when(partner.getId()).thenReturn(42);
		when(partner.getName()).thenReturn("Alice");
		controller = new TradeMasterTradeController(client, name -> "alice".equals(name) ? partner : null);
		firstAccept = acceptWidget(InterfaceID.Trademain.ACCEPT);
		firstStatus = mock(Widget.class);
		when(client.getWidget(InterfaceID.Trademain.STATUS)).thenReturn(firstStatus);
		otherOffer = mock(ItemContainer.class);
		when(otherOffer.getItems()).thenReturn(new Item[0]);
		when(client.getItemContainer(InventoryID.TRADEOTHER)).thenReturn(otherOffer);
	}

	@Test
	public void disabledByDefaultAndDoesNotAcceptExistingTrade()
	{
		controller.onChatMessage(request(), false);
		showFirstScreen();
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verifyNoActions();
	}

	@Test
	public void acceptsOneIncomingRequestUsingActualPlayerOption()
	{
		controller.setEnabled(true);
		controller.onChatMessage(request(), false);
		controller.onChatMessage(request(), false);
		verify(client, times(1)).menuAction(0, 0, MenuAction.PLAYER_SECOND_OPTION,
			42, -1, "Trade with", "Alice");
		assertTrue(controller.isBusy());
	}

	@Test
	public void ignoresRequestsDuringBankingOrOutsideGame()
	{
		controller.setEnabled(true);
		controller.onChatMessage(request(), true);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		controller.onChatMessage(request(), false);
		verifyNoActions();
	}

	@Test
	public void ignoresOrdinaryChatAndUnknownPlayers()
	{
		controller.setEnabled(true);
		ChatMessage message = request();
		message.setType(ChatMessageType.PUBLICCHAT);
		controller.onChatMessage(message, false);
		message.setType(ChatMessageType.TRADEREQ);
		message.setName("Someone else");
		controller.onChatMessage(message, false);
		verifyNoActions();
	}

	@Test
	public void requestExpiresAndCanBeRetried()
	{
		controller.setEnabled(true);
		controller.onChatMessage(request(), false);
		when(client.getTickCount()).thenReturn(12);
		controller.tick(false);
		assertFalse(controller.isBusy());
		controller.onChatMessage(request(), false);
		verify(client, times(2)).menuAction(0, 0, MenuAction.PLAYER_SECOND_OPTION,
			42, -1, "Trade with", "Alice");
	}

	@Test
	public void waitsForPartnerSeparatelyOnBothScreens()
	{
		controller.setEnabled(true);
		showFirstScreen();
		controller.tick(false);
		verifyNoActions();
		when(firstStatus.getText()).thenReturn("<col=00ff00>Other player has accepted.</col>");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 1);
		when(firstStatus.getText()).thenReturn("Waiting for other player...");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 1);

		Widget secondAccept = acceptWidget(InterfaceID.Tradeconfirm.TRADE2ACCEPT);
		when(client.getWidget(InterfaceID.Tradeconfirm.TRADE2ACCEPT)).thenReturn(secondAccept);
		Widget root = mock(Widget.class);
		Widget status = mock(Widget.class);
		when(root.getDynamicChildren()).thenReturn(new Widget[] {status});
		when(client.getWidget(InterfaceID.Tradeconfirm.UNIVERSE)).thenReturn(root);
		controller.tick(false);
		verifyAccept(InterfaceID.Tradeconfirm.TRADE2ACCEPT, 0);
		when(status.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verifyAccept(InterfaceID.Tradeconfirm.TRADE2ACCEPT, 1);
		when(status.getText()).thenReturn("Waiting for other player...");
		when(client.getTickCount()).thenReturn(9);
		controller.tick(false);
		verifyAccept(InterfaceID.Tradeconfirm.TRADE2ACCEPT, 1);
	}

	@Test
	public void changedOfferRequiresFreshPartnerAcceptance()
	{
		controller.setEnabled(true);
		showFirstScreen();
		controller.tick(false);
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 1);

		when(otherOffer.getItems()).thenReturn(new Item[] {new Item(4151, 1)});
		when(client.getTickCount()).thenReturn(6);
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 1);
		when(firstStatus.getText()).thenReturn("");
		controller.tick(false);
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 2);
	}

	@Test
	public void retriesAreSpacedAndBounded()
	{
		controller.setEnabled(true);
		showFirstScreen();
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		for (int tick = 0; tick <= 12; tick++)
		{
			when(client.getTickCount()).thenReturn(tick);
			controller.tick(false);
			if (tick == 2)
			{
				verifyAccept(InterfaceID.Trademain.ACCEPT, 1);
			}
		}
		verifyAccept(InterfaceID.Trademain.ACCEPT, 3);
		assertTrue(controller.status(false).contains("handle manually"));
	}

	@Test
	public void disableAndExternalBusyPreventAccepts()
	{
		controller.setEnabled(true);
		showFirstScreen();
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(true);
		verifyNoActions();
		controller.setEnabled(false);
		controller.tick(false);
		verifyNoActions();
		assertTrue(controller.isBusy()); // Manual trades also block world hopping.
	}

	@Test
	public void reopeningTradeResetsPreviousAcceptance()
	{
		controller.setEnabled(true);
		showFirstScreen();
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		when(firstAccept.isHidden()).thenReturn(true);
		controller.tick(false);
		assertFalse(controller.isBusy());
		when(firstAccept.isHidden()).thenReturn(false);
		when(firstStatus.getText()).thenReturn("");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 1);
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verifyAccept(InterfaceID.Trademain.ACCEPT, 2);
	}

	@Test
	public void legacyAcceptWidgetUsesNativeButtonAction()
	{
		controller.setEnabled(true);
		showFirstScreen();
		when(firstAccept.getActions()).thenReturn(null);
		when(firstAccept.isIf3()).thenReturn(false);
		when(firstStatus.getText()).thenReturn("Other player has accepted.");
		controller.tick(false);
		verify(client).menuAction(0, InterfaceID.Trademain.ACCEPT,
			MenuAction.WIDGET_TYPE_1, 1, -1, "Accept", "");
	}

	private Widget acceptWidget(int id)
	{
		Widget widget = mock(Widget.class);
		when(widget.getId()).thenReturn(id);
		when(widget.getIndex()).thenReturn(-1);
		when(widget.getItemId()).thenReturn(-1);
		when(widget.isIf3()).thenReturn(true);
		when(widget.getActions()).thenReturn(new String[] {"Accept"});
		return widget;
	}

	private void showFirstScreen()
	{
		when(client.getWidget(InterfaceID.Trademain.ACCEPT)).thenReturn(firstAccept);
	}

	private ChatMessage request()
	{
		ChatMessage message = new ChatMessage();
		message.setType(ChatMessageType.TRADEREQ);
		message.setName("<col=ffffff>Alice</col>");
		message.setMessage("wishes to trade with you.");
		return message;
	}

	private void verifyAccept(int widgetId, int count)
	{
		verify(client, times(count)).menuAction(-1, widgetId, MenuAction.CC_OP, 1, -1, "Accept", "");
	}

	private void verifyNoActions()
	{
		verify(client, never()).menuAction(anyInt(), anyInt(), any(MenuAction.class),
			anyInt(), anyInt(), anyString(), anyString());
	}
}
