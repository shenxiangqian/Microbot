package net.runelite.client.plugins.microbot.fanmouse;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import net.runelite.api.Point;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class FanMouseOverlayTest
{
	@Test
	public void fewerThanTwoPointsDoNotCreateTrail()
	{
		assertNull(FanMouseOverlay.createTrailPath(new Point[0]));
		assertNull(FanMouseOverlay.createTrailPath(new Point[]{new Point(1, 2)}));
	}

	@Test
	public void trailStartsAndEndsAtRecordedPoints()
	{
		Path2D path = FanMouseOverlay.createTrailPath(new Point[]{
			new Point(10, 20),
			new Point(30, 40),
			new Point(50, 60)
		});
		assertNotNull(path);

		PathIterator iterator = path.getPathIterator(null);
		double[] coordinates = new double[6];
		assertEquals(PathIterator.SEG_MOVETO, iterator.currentSegment(coordinates));
		assertEquals(10d, coordinates[0], 0d);
		assertEquals(20d, coordinates[1], 0d);

		int lastSegment = -1;
		while (!iterator.isDone())
		{
			lastSegment = iterator.currentSegment(coordinates);
			iterator.next();
		}
		assertEquals(PathIterator.SEG_QUADTO, lastSegment);
		assertEquals(50d, coordinates[2], 0d);
		assertEquals(60d, coordinates[3], 0d);
	}
}
