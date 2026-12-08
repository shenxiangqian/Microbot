/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.mousespeed;

import java.util.Objects;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.SpeedManager;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.support.Flow;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.util.Pair;

final class DelegatingSpeedManager implements SpeedManager
{
	private final SpeedManager delegate;

	DelegatingSpeedManager(SpeedManager delegate)
	{
		this.delegate = Objects.requireNonNull(delegate);
	}

	@Override
	public Pair<Flow, Long> getFlowWithTime(double distance)
	{
		Pair<Flow, Long> original = delegate.getFlowWithTime(distance);
		long adjustedDuration = MouseSpeedService.adjustDuration(original.y);
		if (adjustedDuration == original.y)
		{
			return original;
		}
		return new Pair<>(original.x, adjustedDuration);
	}
}
