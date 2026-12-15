package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.BorderLayout;
import java.lang.reflect.Constructor;
import javax.swing.JButton;
import javax.swing.JPanel;
import net.runelite.client.plugins.PluginDescriptor;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ConsoleCustomizerPluginTest
{
	@Test
	public void pluginIsEnabledByDefaultAndConfigDefaultsAreCompact()
		throws Exception
	{
		PluginDescriptor descriptor = ConsoleCustomizerPlugin.class
			.getAnnotation(PluginDescriptor.class);
		assertNotNull(descriptor);
		assertTrue(descriptor.enabledByDefault());

		Constructor<ConsoleCustomizerPlugin> constructor =
			ConsoleCustomizerPlugin.class.getConstructor();
		assertNotNull(constructor.newInstance());

		ConsoleCustomizerConfig config = new ConsoleCustomizerConfig()
		{
		};
		assertTrue(config.showLogLevel());
		assertFalse(config.showLoggerName());
		assertTrue(config.filterEnabled());
		assertEquals("[WebWalk]\n[Walker]\nFailed to load exit portal config", config.filterKeywords());
		assertFalse(config.filterCaseSensitive());
	}

	@Test
	public void findsShowAndHideConsoleButtonsInNestedToolbar()
	{
		JPanel root = new JPanel(new BorderLayout());
		JPanel toolbar = new JPanel();
		JButton console = new JButton();
		console.setToolTipText("Show console");
		toolbar.add(console);
		root.add(toolbar);

		assertSame(console, ConsoleWindowController.findToggleButton(root));
		console.setToolTipText("Hide console");
		assertSame(console, ConsoleWindowController.findToggleButton(root));
	}
}
