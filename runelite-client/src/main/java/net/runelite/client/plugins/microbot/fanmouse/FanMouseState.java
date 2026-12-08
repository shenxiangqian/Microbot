package net.runelite.client.plugins.microbot.fanmouse;

import java.util.concurrent.atomic.AtomicReference;
import javax.inject.Singleton;
import net.runelite.api.Point;
import net.runelite.client.plugins.microbot.util.input.PointerState;

/**
 * Keeps the custom cursor at the last valid canvas location while preserving
 * last-writer-wins semantics between physical and scripted mouse input.
 */
@Singleton
public class FanMouseState
{
	private final AtomicReference<Point> lastVisiblePosition = new AtomicReference<>();

	public void start()
	{
		Point current = PointerState.get();
		if (isValid(current))
		{
			lastVisiblePosition.set(current);
		}
	}

	public void stop()
	{
		lastVisiblePosition.set(null);
	}

	public Point getDisplayPosition()
	{
		Point current = PointerState.get();
		if (!isValid(current))
		{
			return lastVisiblePosition.get();
		}

		boolean currentWasWrittenByBot = PointerState.hasBotPoint()
			&& current.equals(PointerState.lastBotPoint());
		if (!PointerState.isOutside() || currentWasWrittenByBot)
		{
			lastVisiblePosition.set(current);
		}
		return lastVisiblePosition.get();
	}

	private static boolean isValid(Point point)
	{
		return point != null && point.getX() >= 0 && point.getY() >= 0;
	}
}
