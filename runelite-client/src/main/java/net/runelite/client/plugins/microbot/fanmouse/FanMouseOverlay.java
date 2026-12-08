package net.runelite.client.plugins.microbot.fanmouse;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import javax.inject.Inject;
import net.runelite.api.Point;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.util.mouse.Mouse;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

public class FanMouseOverlay extends Overlay
{
	private static final int CIRCLE_SIZE = 16;
	private static final float CIRCLE_STROKE_WIDTH = 1.5f;
	private static final int FAN_BLADE_COUNT = 3;
	private static final double FAN_ROTATION_DEGREES_PER_SECOND = 8.0 * 60.0;
	private static final Color CIRCLE_COLOR = Color.WHITE;
	private static final Color FAN_COLOR = new Color(255, 255, 255, 180);
	private static final Color TRAIL_COLOR = new Color(200, 200, 200, 120);

	private final FanMouseState state;
	private final long animationStartNanos = System.nanoTime();

	@Inject
	public FanMouseOverlay(FanMouseState state)
	{
		this.state = state;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(PRIORITY_LOW);
		setNaughty();
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Point point = state.getDisplayPosition();
		if (point == null)
		{
			return null;
		}

		AffineTransform previousTransform = graphics.getTransform();
		Color previousColor = graphics.getColor();
		Stroke previousStroke = graphics.getStroke();
		Object previousAntialiasing = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		try
		{
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			drawTrail(graphics, Microbot.getMouse());
			drawCoreElements(graphics, point, rotationDegrees());
		}
		finally
		{
			graphics.setTransform(previousTransform);
			graphics.setColor(previousColor);
			graphics.setStroke(previousStroke);
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, previousAntialiasing);
		}
		return null;
	}

	public void resetTrail()
	{
		Mouse mouse = Microbot.getMouse();
		if (mouse == null)
		{
			return;
		}
		mouse.getTimer().stop();
		mouse.getPoints().clear();
	}

	static Path2D createTrailPath(Point[] points)
	{
		if (points == null || points.length < 2)
		{
			return null;
		}

		Path2D path = new Path2D.Double();
		Point first = points[0];
		path.moveTo(first.getX(), first.getY());

		for (int i = 1; i < points.length - 2; i++)
		{
			Point current = points[i];
			Point next = points[i + 1];
			double middleX = (current.getX() + next.getX()) / 2.0;
			double middleY = (current.getY() + next.getY()) / 2.0;
			path.quadTo(current.getX(), current.getY(), middleX, middleY);
		}

		Point secondLast = points[points.length - 2];
		Point last = points[points.length - 1];
		path.quadTo(secondLast.getX(), secondLast.getY(), last.getX(), last.getY());
		return path;
	}

	private static void drawTrail(Graphics2D graphics, Mouse mouse)
	{
		if (mouse == null)
		{
			return;
		}

		Point[] points = mouse.getPoints().toArray(new Point[0]);
		if (points.length == 0)
		{
			mouse.getTimer().stop();
			return;
		}
		if (!mouse.getTimer().isRunning())
		{
			mouse.getTimer().start();
		}

		Path2D path = createTrailPath(points);
		if (path != null)
		{
			graphics.setColor(TRAIL_COLOR);
			graphics.setStroke(new BasicStroke(
				2f,
				BasicStroke.CAP_ROUND,
				BasicStroke.JOIN_ROUND));
			graphics.draw(path);
		}
	}

	private static void drawCoreElements(Graphics2D graphics, Point point, double rotationDegrees)
	{
		int x = point.getX();
		int y = point.getY();
		int radius = CIRCLE_SIZE / 2;

		graphics.setColor(CIRCLE_COLOR);
		graphics.setStroke(new BasicStroke(CIRCLE_STROKE_WIDTH));
		graphics.draw(new Ellipse2D.Double(
			x - radius,
			y - radius,
			CIRCLE_SIZE,
			CIRCLE_SIZE));

		AffineTransform previousTransform = graphics.getTransform();
		graphics.translate(x, y);
		graphics.rotate(Math.toRadians(rotationDegrees));
		drawFanBlades(graphics, radius - 1);
		graphics.setTransform(previousTransform);
	}

	private static void drawFanBlades(Graphics2D graphics, int bladeRadius)
	{
		graphics.setColor(FAN_COLOR);
		graphics.setStroke(new BasicStroke(1.2f));

		double bladeAngleStep = 360.0 / FAN_BLADE_COUNT;
		for (int i = 0; i < FAN_BLADE_COUNT; i++)
		{
			AffineTransform previousTransform = graphics.getTransform();
			graphics.rotate(Math.toRadians(i * bladeAngleStep));

			Path2D blade = new Path2D.Double();
			blade.moveTo(0, 0);
			blade.lineTo(bladeRadius, -1);
			blade.lineTo(bladeRadius, 1);
			blade.closePath();
			graphics.fill(blade);
			graphics.draw(blade);
			graphics.setTransform(previousTransform);
		}

		graphics.fill(new Ellipse2D.Double(-1, -1, 2, 2));
	}

	private double rotationDegrees()
	{
		double elapsedSeconds = (System.nanoTime() - animationStartNanos) / 1_000_000_000.0;
		return elapsedSeconds * FAN_ROTATION_DEGREES_PER_SECOND % 360.0;
	}
}
