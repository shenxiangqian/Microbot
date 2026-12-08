/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.mousespeed;

final class MouseSpeedCurve
{
	private static final int NEUTRAL_SPEED = 50;
	private static final double SLOWEST_DURATION_MULTIPLIER = 8.0;
	private static final double FASTEST_DURATION_MULTIPLIER = 0.10;

	private MouseSpeedCurve()
	{
	}

	static long scaleDuration(long originalDuration, int speed)
	{
		if (originalDuration <= 0)
		{
			return originalDuration;
		}

		double multiplier;
		if (speed <= NEUTRAL_SPEED)
		{
			multiplier = Math.pow(
				SLOWEST_DURATION_MULTIPLIER,
				(double) (NEUTRAL_SPEED - speed) / (NEUTRAL_SPEED - MouseSpeedService.MIN_SPEED));
		}
		else
		{
			multiplier = Math.pow(
				FASTEST_DURATION_MULTIPLIER,
				(double) (speed - NEUTRAL_SPEED) / (MouseSpeedService.MAX_SPEED - NEUTRAL_SPEED));
		}

		return Math.max(1L, Math.round(originalDuration * multiplier));
	}
}
