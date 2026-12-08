package net.runelite.client.plugins.microbot.mousespeed;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MouseSpeedServiceTest
{
	@After
	public void tearDown()
	{
		MouseSpeedService.reset();
	}

	@Test
	public void remainsInactiveUntilExplicitlyConfigured()
	{
		assertFalse(MouseSpeedService.isActive());
		assertFalse(MouseSpeedService.getSpeed().isPresent());
	}

	@Test
	public void storesAndReplacesGlobalSpeed()
	{
		MouseSpeedService.setSpeed(20);
		assertEquals(20, MouseSpeedService.getSpeed().getAsInt());

		MouseSpeedService.setSpeed(80);
		assertEquals(80, MouseSpeedService.getSpeed().getAsInt());
		assertTrue(MouseSpeedService.isActive());
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsSpeedBelowRange()
	{
		MouseSpeedService.setSpeed(0);
	}

	@Test(expected = IllegalArgumentException.class)
	public void rejectsSpeedAboveRange()
	{
		MouseSpeedService.setSpeed(101);
	}

	@Test
	public void resetRestoresUnconfiguredState()
	{
		MouseSpeedService.setSpeed(80);
		MouseSpeedService.reset();

		assertFalse(MouseSpeedService.isActive());
		assertFalse(MouseSpeedService.getSpeed().isPresent());
	}
}
