package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.plugins.microbot.preloginoverlay.PreLoginOverlayRenderer.RenderResult;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.PreLoginOverlayRenderSupport;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PreLoginOverlayRendererTest
{
	private Client client;
	private PreLoginOverlayRenderSupport support;
	private PreLoginOverlayRenderer renderer;
	private BufferedImage image;

	@Before
	public void setUp()
	{
		client = mock(Client.class);
		when(client.getCanvas()).thenReturn(mock(Canvas.class));
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		when(client.getRealDimensions()).thenReturn(new Dimension(100, 80));
		when(client.getCanvasWidth()).thenReturn(100);
		when(client.getCanvasHeight()).thenReturn(80);
		when(client.isResized()).thenReturn(true);
		support = mock(PreLoginOverlayRenderSupport.class);
		when(support.getAbsoluteLocation(any())).thenAnswer(invocation ->
			((Overlay) invocation.getArgument(0)).getBounds().getLocation());
		renderer = new PreLoginOverlayRenderer(client, new RuneLiteConfig() { }, support);
		image = new BufferedImage(100, 80, BufferedImage.TYPE_INT_ARGB);
	}

	@Test
	public void dynamicOverlayReturningNullStillPaintsAtLogicalCoordinates()
	{
		TestOverlay overlay = new TestOverlay(graphics ->
		{
			graphics.setColor(Color.RED);
			graphics.fillRect(4, 6, 3, 3);
		});

		assertEquals(RenderResult.RENDERED, render(List.of(overlay)));
		assertEquals(Color.RED.getRGB(), image.getRGB(4, 6));
		assertEquals(0, image.getRGB(3, 6));
		assertEquals(new Dimension(), overlay.getBounds().getSize());
	}

	@Test
	public void convertedOriginIsClampedBeforePreferredSizeAndOriginalLocationIsRestored()
	{
		TestOverlay overlay = new TestOverlay(graphics ->
		{
			graphics.setColor(Color.RED);
			graphics.fillRect(0, 0, 2, 2);
		});
		overlay.getBounds().setBounds(11, 12, 20, 20);
		overlay.setPreferredLocation(new Point(-5, -5));
		overlay.setPreferredSize(new Dimension(40, 30));
		overlay.resultSize = new Dimension(25, 15);
		when(support.getAbsoluteLocation(overlay)).thenReturn(new Point(95, 75));

		assertEquals(RenderResult.RENDERED, render(List.of(overlay)));
		assertEquals(new Rectangle(80, 60, 40, 30), overlay.boundsDuringRender);
		assertEquals(new Rectangle(11, 12, 25, 15), overlay.getBounds());
		assertEquals(Color.RED.getRGB(), image.getRGB(80, 60));
		assertEquals(new Point(-5, -5), overlay.getPreferredLocation());
	}

	@Test
	public void fixedViewportAndParentBoundsAreBothApplied()
	{
		when(client.isResized()).thenReturn(false);
		when(client.getViewportXOffset()).thenReturn(10);
		when(client.getViewportYOffset()).thenReturn(12);
		when(client.getViewportWidth()).thenReturn(60);
		when(client.getViewportHeight()).thenReturn(40);
		TestOverlay overlay = new TestOverlay(graphics ->
		{
			graphics.setColor(Color.RED);
			graphics.fillRect(-100, -100, 300, 300);
		});
		overlay.setLayer(OverlayLayer.UNDER_WIDGETS);
		overlay.parent = new Rectangle(5, 15, 30, 50);

		assertEquals(RenderResult.RENDERED, render(List.of(overlay)));
		assertEquals(Color.RED.getRGB(), image.getRGB(10, 15));
		assertEquals(Color.RED.getRGB(), image.getRGB(34, 51));
		assertEquals(0, image.getRGB(9, 20));
		assertEquals(0, image.getRGB(35, 20));
		assertEquals(0, image.getRGB(20, 52));
	}

	@Test
	public void overlaysAreOrderedByLayerThenNativeDynamicPriority()
	{
		List<String> order = new ArrayList<>();
		TestOverlay topHigh = new TestOverlay(graphics -> order.add("top-high"));
		topHigh.setPriority(Overlay.PRIORITY_HIGH);
		TestOverlay underHigh = new TestOverlay(graphics -> order.add("under-high"));
		underHigh.setLayer(OverlayLayer.UNDER_WIDGETS);
		underHigh.setPriority(Overlay.PRIORITY_HIGH);
		TestOverlay topLow = new TestOverlay(graphics -> order.add("top-low"));
		topLow.setPriority(Overlay.PRIORITY_LOW);

		assertEquals(RenderResult.RENDERED, render(List.of(topHigh, underHigh, topLow)));
		assertEquals(List.of("under-high", "top-low", "top-high"), order);
	}

	@Test
	public void failingOverlayCannotChangeNextOverlaysGraphicsState()
	{
		TestOverlay broken = new TestOverlay(graphics ->
		{
			graphics.translate(90, 70);
			graphics.setClip(0, 0, 1, 1);
			throw new IllegalStateException("Temporary render failure");
		});
		broken.setPriority(Overlay.PRIORITY_LOW);
		TestOverlay healthy = new TestOverlay(graphics ->
		{
			graphics.setColor(Color.BLUE);
			graphics.fillRect(7, 8, 2, 2);
		});
		healthy.setPriority(Overlay.PRIORITY_HIGH);

		assertEquals(RenderResult.RENDERED, render(List.of(healthy, broken)));
		assertEquals(Color.BLUE.getRGB(), image.getRGB(7, 8));
		assertEquals(new Point(), broken.getBounds().getLocation());
	}

	@Test
	public void manualOverlaysAreSkippedAndFailuresAreReported()
	{
		TestOverlay manual = new TestOverlay(graphics -> { });
		manual.setLayer(OverlayLayer.MANUAL);
		assertEquals(RenderResult.NO_OVERLAYS, render(List.of(manual)));
		assertFalse(manual.rendered);

		TestOverlay broken = new TestOverlay(graphics ->
		{
			throw new IllegalStateException("Temporary render failure");
		});
		assertEquals(RenderResult.ALL_OVERLAYS_FAILED, render(List.of(broken)));
	}

	@Test
	public void staleGeometryAndMismatchedBufferSizesAreRejected()
	{
		TestOverlay overlay = new TestOverlay(graphics -> { });
		PreLoginOverlayRenderer.Geometry before = renderer.captureGeometry();
		when(client.getRealDimensions()).thenReturn(new Dimension(110, 80));
		assertFalse(before.sameLayout(renderer.captureGeometry()));
		assertEquals(RenderResult.INVALID_GEOMETRY, render(List.of(overlay)));
		assertFalse(overlay.rendered);

		when(client.getRealDimensions()).thenReturn(new Dimension(100, 80));
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		assertEquals(RenderResult.INVALID_GEOMETRY, render(List.of(overlay)));
		assertFalse(overlay.rendered);
	}

	private RenderResult render(List<Overlay> overlays)
	{
		return renderer.render(image, overlays, renderer.captureGeometry());
	}

	private static final class TestOverlay extends Overlay
	{
		private final Consumer<Graphics2D> painter;
		private Dimension resultSize;
		private Rectangle parent;
		private Rectangle boundsDuringRender;
		private boolean rendered;

		private TestOverlay(Consumer<Graphics2D> painter)
		{
			this.painter = painter;
			setPosition(OverlayPosition.DYNAMIC);
			setLayer(OverlayLayer.ALWAYS_ON_TOP);
		}

		@Override
		public Rectangle getParentBounds()
		{
			return parent;
		}

		@Override
		public Dimension render(Graphics2D graphics)
		{
			rendered = true;
			boundsDuringRender = new Rectangle(getBounds());
			painter.accept(graphics);
			return resultSize;
		}
	}
}
