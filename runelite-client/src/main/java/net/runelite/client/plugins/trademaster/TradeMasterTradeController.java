/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import java.util.function.Function;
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
import net.runelite.client.util.Text;

/** Non-blocking trade actions. All methods are called on the client thread. */
final class TradeMasterTradeController
{
	private static final int REQUEST_TIMEOUT_TICKS = 12;
	private static final int ACCEPT_RETRY_TICKS = 3;
	private static final int MAX_ACCEPT_ATTEMPTS = 3;
	private static final String REQUEST_TEXT = "wishes to trade with you.";
	private static final String OTHER_ACCEPTED = "other player has accepted";
	private static final String SELF_ACCEPTED = "waiting for other player";

	private enum Screen
	{
		NONE, OFFER, CONFIRM
	}

	private final Client client;
	private final Function<String, Player> findPlayer;
	private boolean enabled;
	private boolean requestPending;
	private int requestExpires;
	private Screen screen = Screen.NONE;
	private String offer;
	private boolean waitForFreshAcceptance;
	private int acceptAttempts;
	private int lastAcceptTick;

	TradeMasterTradeController(Client client, Function<String, Player> findPlayer)
	{
		this.client = client;
		this.findPlayer = findPlayer;
	}

	void setEnabled(boolean enabled)
	{
		this.enabled = enabled;
		reset();
	}

	boolean isBusy()
	{
		return requestPending || currentScreen() != Screen.NONE;
	}

	void onChatMessage(ChatMessage event, boolean externalBusy)
	{
		if (!enabled || externalBusy || client.getGameState() != GameState.LOGGED_IN
			|| event.getType() != ChatMessageType.TRADEREQ || isBusy()
			|| !normalize(event.getMessage()).contains(REQUEST_TEXT))
		{
			return;
		}

		String name = normalize(event.getName());
		if (name.isEmpty())
		{
			final String message = normalize(event.getMessage());
			name = message.substring(0, message.indexOf(REQUEST_TEXT)).trim();
		}
		final Player player = findPlayer.apply(name);
		final String[] options = client.getPlayerOptions();
		if (player == null || player == client.getLocalPlayer() || options == null)
		{
			return;
		}

		for (int i = 0; i < Math.min(options.length, 8); i++)
		{
			if ("trade with".equals(normalize(options[i])))
			{
				requestPending = true;
				requestExpires = client.getTickCount() + REQUEST_TIMEOUT_TICKS;
				client.menuAction(0, 0, MenuAction.of(MenuAction.PLAYER_FIRST_OPTION.getId() + i),
					player.getId(), -1, options[i], player.getName());
				return;
			}
		}
	}

	void tick(boolean externalBusy)
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			reset();
			return;
		}

		final Screen current = currentScreen();
		if (current != screen)
		{
			reset();
			screen = current;
		}
		if (current == Screen.NONE)
		{
			if (requestPending && client.getTickCount() >= requestExpires)
			{
				requestPending = false;
			}
			return;
		}
		requestPending = false;
		if (!enabled || externalBusy)
		{
			return;
		}

		final String currentOffer = offerSnapshot(current);
		final boolean otherAccepted = otherAccepted(current);
		if (offer != null && !offer.equals(currentOffer))
		{
			// Never act on an acceptance label left over from the previous offer.
			waitForFreshAcceptance = true;
			acceptAttempts = 0;
		}
		offer = currentOffer;
		if (!otherAccepted)
		{
			waitForFreshAcceptance = false;
			acceptAttempts = 0;
			return;
		}
		if (waitForFreshAcceptance || selfAccepted(current) || acceptAttempts >= MAX_ACCEPT_ATTEMPTS)
		{
			return;
		}
		if (acceptAttempts > 0 && client.getTickCount() - lastAcceptTick < ACCEPT_RETRY_TICKS)
		{
			return;
		}

		final Widget accept = client.getWidget(current == Screen.OFFER
			? InterfaceID.Trademain.ACCEPT : InterfaceID.Tradeconfirm.TRADE2ACCEPT);
		if (clickAccept(accept, 0))
		{
			acceptAttempts++;
			lastAcceptTick = client.getTickCount();
		}
	}

	String status(boolean externalBusy)
	{
		if (!enabled)
		{
			return "Auto trade: Off";
		}
		if (externalBusy)
		{
			return "Auto trade: Paused during banking/world hop";
		}
		if (requestPending)
		{
			return "Auto trade: Waiting for trade screen";
		}
		if (screen == Screen.NONE)
		{
			return "Auto trade: Waiting for request";
		}
		if (acceptAttempts >= MAX_ACCEPT_ATTEMPTS && !selfAccepted(screen))
		{
			return "Auto trade: Accept did not respond; handle manually";
		}
		return "Auto trade: Page " + (screen == Screen.OFFER ? "1" : "2") + ", "
			+ (selfAccepted(screen) ? "accepted; waiting for other player" : "waiting for other player to accept");
	}

	private Screen currentScreen()
	{
		if (visible(client.getWidget(InterfaceID.Tradeconfirm.TRADE2ACCEPT)))
		{
			return Screen.CONFIRM;
		}
		return visible(client.getWidget(InterfaceID.Trademain.ACCEPT)) ? Screen.OFFER : Screen.NONE;
	}

	private boolean otherAccepted(Screen current)
	{
		return current == Screen.OFFER
			? widgetText(InterfaceID.Trademain.STATUS).contains(OTHER_ACCEPTED)
			: containsStatus(client.getWidget(InterfaceID.Tradeconfirm.UNIVERSE), OTHER_ACCEPTED, 0);
	}

	private boolean selfAccepted(Screen current)
	{
		return current == Screen.OFFER
			? widgetText(InterfaceID.Trademain.STATUS).contains(SELF_ACCEPTED)
			: containsStatus(client.getWidget(InterfaceID.Tradeconfirm.UNIVERSE), SELF_ACCEPTED, 0);
	}

	private String offerSnapshot(Screen current)
	{
		final StringBuilder snapshot = new StringBuilder();
		appendItems(snapshot, client.getItemContainer(InventoryID.TRADE));
		appendItems(snapshot, client.getItemContainer(InventoryID.TRADEOTHER));
		if (current == Screen.CONFIRM)
		{
			snapshot.append(widgetText(InterfaceID.Tradeconfirm.TRADEOPPONENT)).append('|')
				.append(widgetText(InterfaceID.Tradeconfirm.YOUR_OFFER)).append('|')
				.append(widgetText(InterfaceID.Tradeconfirm.OTHER_OFFER));
		}
		else
		{
			snapshot.append(widgetText(InterfaceID.Trademain.TITLE));
		}
		return snapshot.toString();
	}

	private static void appendItems(StringBuilder snapshot, ItemContainer container)
	{
		snapshot.append('|');
		if (container != null)
		{
			for (Item item : container.getItems())
			{
				if (item != null)
				{
					snapshot.append(item.getId()).append(':').append(item.getQuantity()).append(';');
				}
			}
		}
	}

	private String widgetText(int id)
	{
		final Widget widget = client.getWidget(id);
		return visible(widget) ? normalize(widget.getText()) : "";
	}

	private boolean clickAccept(Widget widget, int depth)
	{
		if (!visible(widget) || depth > 10)
		{
			return false;
		}
		final String[] actions = widget.getActions();
		if (actions != null)
		{
			for (int i = 0; i < actions.length; i++)
			{
				if ("accept".equals(normalize(actions[i])))
				{
					client.menuAction(widget.getIndex(), widget.getId(),
						i < 5 ? MenuAction.CC_OP : MenuAction.CC_OP_LOW_PRIORITY,
						i + 1, widget.getItemId(), "Accept", "");
					return true;
				}
			}
		}
		if (!widget.isIf3())
		{
			client.menuAction(0, widget.getId(), MenuAction.WIDGET_TYPE_1, 1, -1, "Accept", "");
			return true;
		}
		for (Widget[] children : children(widget))
		{
			if (children != null)
			{
				for (Widget child : children)
				{
					if (clickAccept(child, depth + 1))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean containsStatus(Widget widget, String status, int depth)
	{
		if (!visible(widget) || depth > 10)
		{
			return false;
		}
		if (normalize(widget.getText()).contains(status))
		{
			return true;
		}
		for (Widget[] children : children(widget))
		{
			if (children != null)
			{
				for (Widget child : children)
				{
					if (containsStatus(child, status, depth + 1))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	private static Widget[][] children(Widget widget)
	{
		return new Widget[][] {widget.getDynamicChildren(), widget.getStaticChildren(), widget.getNestedChildren()};
	}

	private static boolean visible(Widget widget)
	{
		return widget != null && !widget.isHidden();
	}

	static String normalize(String text)
	{
		return text == null ? "" : Text.standardize(text.replace("<br>", " "));
	}

	private void reset()
	{
		requestPending = false;
		screen = Screen.NONE;
		offer = null;
		waitForFreshAcceptance = false;
		acceptAttempts = 0;
	}
}
