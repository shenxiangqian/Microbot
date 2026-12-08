/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.mousespeed;

import javax.inject.Inject;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.NaturalMouse;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.MouseMotionFactory;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.SpeedManager;

public class SpeedControlledNaturalMouse extends NaturalMouse
{
	@Inject
	public SpeedControlledNaturalMouse()
	{
		super();
	}

	@Override
	public MouseMotionFactory getFactory()
	{
		return decorate(super.getFactory());
	}

	static MouseMotionFactory decorate(MouseMotionFactory factory)
	{
		synchronized (factory.getNature())
		{
			SpeedManager speedManager = factory.getSpeedManager();
			if (!(speedManager instanceof DelegatingSpeedManager))
			{
				factory.setSpeedManager(new DelegatingSpeedManager(speedManager));
			}
		}
		return factory;
	}
}
