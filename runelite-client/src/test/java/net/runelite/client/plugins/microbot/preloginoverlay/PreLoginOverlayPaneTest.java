package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.ui.overlay.PreLoginOverlayRenderSupport;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PreLoginOverlayPaneTest
{
	private Client client;
	private PreLoginOverlayRenderer renderer;
	private BufferedImage frame;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		when(client.getCanvas()).thenReturn(mock(Canvas.class));
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getRealDimensions()).thenReturn(new Dimension(20, 10));
		when(client.getCanvasWidth()).thenReturn(20);
		when(client.getCanvasHeight()).thenReturn(10);
		when(client.isStretchedEnabled()).thenReturn(true);
		when(client.isStretchedFast()).thenReturn(true);
		when(client.getStretchedDimensions()).thenReturn(new Dimension(40, 20));
		renderer = new PreLoginOverlayRenderer(client, new RuneLiteConfig() { }, mock(PreLoginOverlayRenderSupport.class));
		frame = new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB);
		frame.setRGB(3, 4, Color.RED.getRGB());
	}

	@Test
	public void explicitGameStretchLeavesCanvasMarginsTransparent() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			PreLoginOverlayPane pane = createPane();
			BufferedImage target = paint(pane, 1);
			assertEquals(Color.RED.getRGB(), target.getRGB(6, 8));
			assertEquals(Color.RED.getRGB(), target.getRGB(7, 9));
			assertEquals(0, target.getRGB(8, 8));
			assertEquals(0, target.getRGB(44, 24));
			assertFalse(pane.contains(6, 8));
		});
	}

	@Test
	public void swingDpiTransformIsAppliedOnceAfterGameStretch() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			BufferedImage target = paint(createPane(), 2);
			assertEquals(Color.RED.getRGB(), target.getRGB(12, 16));
			assertEquals(Color.RED.getRGB(), target.getRGB(15, 19));
			assertEquals(0, target.getRGB(16, 16));
		});
	}

	@Test
	public void canvasResizeOrClearPreventsStaleFrameFromPainting() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			PreLoginOverlayPane pane = createPane();
			pane.setSize(49, 30);
			assertEquals(0, paint(pane, 1).getRGB(6, 8));
			pane.setSize(50, 30);
			pane.clearFrame();
			assertEquals(0, paint(pane, 1).getRGB(6, 8));
		});
	}

	@Test
	public void disabledGameStretchPreservesLogicalSize() throws Exception
	{
		when(client.isStretchedEnabled()).thenReturn(false);
		SwingUtilities.invokeAndWait(() ->
		{
			BufferedImage target = paint(createPane(), 1);
			assertEquals(Color.RED.getRGB(), target.getRGB(3, 4));
			assertEquals(0, target.getRGB(6, 8));
		});
	}

	private PreLoginOverlayPane createPane()
	{
		PreLoginOverlayPane pane = new PreLoginOverlayPane();
		pane.setSize(50, 30);
		pane.setFrame(frame, renderer.captureGeometry(), new Dimension(50, 30));
		return pane;
	}

	private static BufferedImage paint(PreLoginOverlayPane pane, int dpiScale)
	{
		BufferedImage target = new BufferedImage(50 * dpiScale, 30 * dpiScale, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = target.createGraphics();
		try
		{
			graphics.scale(dpiScale, dpiScale);
			pane.paintComponent(graphics);
		}
		finally
		{
			graphics.dispose();
		}
		return target;
	}
}
