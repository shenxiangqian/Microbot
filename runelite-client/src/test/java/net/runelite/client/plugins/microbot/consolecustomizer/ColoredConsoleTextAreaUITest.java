package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import java.awt.Color;
import net.runelite.client.ui.ColorScheme;
import org.junit.Test;

import static org.junit.Assert.assertSame;

public class ColoredConsoleTextAreaUITest
{
	@Test
	public void mapsLevelsToRequestedColors()
	{
		Color normal = new Color(12, 34, 56);

		assertSame(
			ColorScheme.LIGHT_GRAY_COLOR,
			ColoredConsoleTextAreaUI.colorFor(Level.TRACE, normal));
		assertSame(
			ColorScheme.LIGHT_GRAY_COLOR,
			ColoredConsoleTextAreaUI.colorFor(Level.DEBUG, normal));
		assertSame(
			normal,
			ColoredConsoleTextAreaUI.colorFor(Level.INFO, normal));
		assertSame(
			ColorScheme.PROGRESS_INPROGRESS_COLOR,
			ColoredConsoleTextAreaUI.colorFor(Level.WARN, normal));
		assertSame(
			ColorScheme.PROGRESS_ERROR_COLOR,
			ColoredConsoleTextAreaUI.colorFor(Level.ERROR, normal));
		assertSame(
			normal,
			ColoredConsoleTextAreaUI.colorFor(null, normal));
	}
}
