package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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

	@Test
	public void paintsTextUsingActualEventLevel() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			Level[] levels = {Level.TRACE, Level.DEBUG, Level.INFO, Level.WARN, Level.ERROR};
			Color[] colors = {
				ColorScheme.LIGHT_GRAY_COLOR,
				ColorScheme.LIGHT_GRAY_COLOR,
				Color.WHITE,
				ColorScheme.PROGRESS_INPROGRESS_COLOR,
				ColorScheme.PROGRESS_ERROR_COLOR
			};
			for (int i = 0; i < levels.length; i++)
			{
				String text = "12:34:56 Sample log without a level prefix\n";
				ConsoleLogColorRegistry registry = new ConsoleLogColorRegistry();
				registry.record(text, levels[i]);
				JTextArea textArea = createTextArea(text, registry, 600);
				BufferedImage image = paint(textArea);

				assertTrue("Missing rendered color for " + levels[i], countPixels(image, colors[i]) > 0);
				if (levels[i] != Level.INFO)
				{
					assertEquals("Default foreground replaced " + levels[i], 0, countPixels(image, Color.WHITE));
				}
			}
		});
	}

	@Test
	public void paintsWrappedMessageAndMultilineStackTraceInSameColor() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			String text = "Failed request with a long message that must wrap across the console width.\n"
				+ "\tat sample.Script.run(Script.java:42)\nCaused by: sample failure\n";
			ConsoleLogColorRegistry registry = new ConsoleLogColorRegistry();
			registry.record(text, Level.ERROR);
			JTextArea textArea = createTextArea(text, registry, 150);
			BufferedImage image = paint(textArea);
			Color expectedColor = ColorScheme.PROGRESS_ERROR_COLOR;
			int lineHeight = textArea.getFontMetrics(textArea.getFont()).getHeight();
			int paintedLines = 0;
			for (int y = 0; y + lineHeight <= image.getHeight(); y += lineHeight)
			{
				if (countPixels(image, expectedColor, new Rectangle(0, y, image.getWidth(), lineHeight)) > 0)
				{
					paintedLines++;
				}
			}

			assertTrue("Message must wrap beyond its three explicit lines", paintedLines > 3);
			assertEquals("Wrapped or stack-trace text lost its event color", 0, countPixels(image, Color.WHITE));
		});
	}

	@Test
	public void paintsAdjacentLevelsWithoutColoringPlainOutput() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			ConsoleLogColorRegistry registry = new ConsoleLogColorRegistry();
			registry.record("warning ", Level.WARN);
			registry.record("error ", Level.ERROR);
			JTextArea textArea = createTextArea("plain warning error tail\n", registry, 600);
			BufferedImage image = paint(textArea);

			assertTrue(countPixels(image, Color.WHITE) > 0);
			assertTrue(countPixels(image, ColorScheme.PROGRESS_INPROGRESS_COLOR) > 0);
			assertTrue(countPixels(image, ColorScheme.PROGRESS_ERROR_COLOR) > 0);
		});
	}

	@Test
	public void preservesSelectionTextColor() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			String text = "Selected error message";
			ConsoleLogColorRegistry registry = new ConsoleLogColorRegistry();
			registry.record(text, Level.ERROR);
			JTextArea textArea = createTextArea(text, registry, 600);
			textArea.setSelectionColor(Color.BLUE);
			textArea.setSelectedTextColor(Color.GREEN);
			textArea.selectAll();
			textArea.getCaret().setSelectionVisible(true);

			assertTrue("Selected text must remain readable", countPixels(paint(textArea), Color.GREEN) > 0);
		});
	}

	private static JTextArea createTextArea(String text, ConsoleLogColorRegistry registry, int width)
	{
		JTextArea textArea = new JTextArea();
		textArea.setLineWrap(true);
		textArea.setWrapStyleWord(true);
		textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 18));
		textArea.setForeground(Color.WHITE);
		textArea.setBackground(Color.BLACK);
		textArea.setBorder(null);
		textArea.setMargin(new Insets(0, 0, 0, 0));
		textArea.setUI(new ColoredConsoleTextAreaUI(registry));
		textArea.setText(text);
		registry.insert(0, text);
		textArea.getCaret().setVisible(false);
		textArea.setSize(width, 600);
		return textArea;
	}

	private static BufferedImage paint(JTextArea textArea)
	{
		BufferedImage image = new BufferedImage(textArea.getWidth(), textArea.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		try
		{
			graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			textArea.paint(graphics);
		}
		finally
		{
			graphics.dispose();
		}
		return image;
	}

	private static int countPixels(BufferedImage image, Color color)
	{
		return countPixels(image, color, new Rectangle(0, 0, image.getWidth(), image.getHeight()));
	}

	private static int countPixels(BufferedImage image, Color color, Rectangle bounds)
	{
		int count = 0;
		for (int y = bounds.y; y < bounds.y + bounds.height; y++)
		{
			for (int x = bounds.x; x < bounds.x + bounds.width; x++)
			{
				if (image.getRGB(x, y) == color.getRGB())
				{
					count++;
				}
			}
		}
		return count;
	}
}
