/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.mousespeed;

import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Process-wide speed override for Microbot's natural mouse movement.
 *
 * <p>A value is only active after {@link #setSpeed(int)} is called. Until then, and after
 * {@link #reset()}, the original speed manager result is returned unchanged.</p>
 */
public final class MouseSpeedService
{
	public static final int MIN_SPEED = 1;
	public static final int MAX_SPEED = 100;
	private static final int UNSET = 0;
	private static final AtomicInteger SPEED = new AtomicInteger(UNSET);

	private MouseSpeedService()
	{
	}

	public static void setSpeed(int speed)
	{
		validate(speed);
		SPEED.set(speed);
	}

	public static void reset()
	{
		SPEED.set(UNSET);
	}

	public static OptionalInt getSpeed()
	{
		int speed = SPEED.get();
		return speed == UNSET ? OptionalInt.empty() : OptionalInt.of(speed);
	}

	public static boolean isActive()
	{
		return SPEED.get() != UNSET;
	}

	static long adjustDuration(long originalDuration)
	{
		int speed = SPEED.get();
		return speed == UNSET
			? originalDuration
			: MouseSpeedCurve.scaleDuration(originalDuration, speed);
	}

	private static void validate(int speed)
	{
		if (speed < MIN_SPEED || speed > MAX_SPEED)
		{
			throw new IllegalArgumentException(
				"Mouse speed must be between " + MIN_SPEED + " and " + MAX_SPEED + '.');
		}
	}
}
