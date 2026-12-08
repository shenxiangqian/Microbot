package net.runelite.client.plugins.microbot.mousespeed;

import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.MouseMotionFactory;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.api.SpeedManager;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.support.Flow;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.util.FlowTemplates;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.util.Pair;
import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SpeedControlledNaturalMouseTest
{
	@Test
	public void factoryDecorationIsIdempotent()
	{
		MouseMotionFactory factory = new MouseMotionFactory();
		Flow flow = new Flow(FlowTemplates.variatingFlow());
		SpeedManager original = distance -> new Pair<>(flow, 300L);
		factory.setSpeedManager(original);

		assertSame(factory, SpeedControlledNaturalMouse.decorate(factory));
		SpeedManager decorated = factory.getSpeedManager();
		assertTrue(decorated instanceof DelegatingSpeedManager);

		SpeedControlledNaturalMouse.decorate(factory);
		assertSame(decorated, factory.getSpeedManager());
	}

	@Test
	public void pluginIsAlwaysOn()
		throws Exception
	{
		PluginDescriptor descriptor = MouseSpeedPlugin.class
			.getAnnotation(PluginDescriptor.class);
		assertNotNull(descriptor);
		assertTrue(descriptor.alwaysOn());
		assertNotNull(MouseSpeedPlugin.class.getConstructor().newInstance());
	}
}
