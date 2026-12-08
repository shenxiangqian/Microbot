package net.runelite.client.plugins.microbot.mousespeed;

import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.SpeedManager;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.support.Flow;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.util.FlowTemplates;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.util.Pair;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class DelegatingSpeedManagerTest
{
	private Flow flow;
	private Pair<Flow, Long> original;
	private DelegatingSpeedManager manager;

	@Before
	public void setUp()
	{
		flow = new Flow(FlowTemplates.variatingFlow());
		original = new Pair<>(flow, 300L);
		SpeedManager delegate = distance -> original;
		manager = new DelegatingSpeedManager(delegate);
	}

	@After
	public void tearDown()
	{
		MouseSpeedService.reset();
	}

	@Test
	public void delegatesWithoutAllocatingWhenNoSpeedIsSet()
	{
		assertSame(original, manager.getFlowWithTime(100));
	}

	@Test
	public void speedOneUsesSlowestDuration()
	{
		MouseSpeedService.setSpeed(1);

		Pair<Flow, Long> adjusted = manager.getFlowWithTime(100);
		assertSame(flow, adjusted.x);
		assertEquals(Long.valueOf(2400L), adjusted.y);
	}

	@Test
	public void speedFiftyKeepsOriginalDuration()
	{
		MouseSpeedService.setSpeed(50);

		assertSame(original, manager.getFlowWithTime(100));
	}

	@Test
	public void speedOneHundredUsesFastestDuration()
	{
		MouseSpeedService.setSpeed(100);

		Pair<Flow, Long> adjusted = manager.getFlowWithTime(100);
		assertSame(flow, adjusted.x);
		assertEquals(Long.valueOf(30L), adjusted.y);
	}

	@Test
	public void endpointsHaveClearlySeparatedDurations()
	{
		MouseSpeedService.setSpeed(1);
		long slowDuration = manager.getFlowWithTime(100).y;

		MouseSpeedService.setSpeed(99);
		long fastDuration = manager.getFlowWithTime(100).y;

		assertTrue(slowDuration > fastDuration * 50);
	}
}
