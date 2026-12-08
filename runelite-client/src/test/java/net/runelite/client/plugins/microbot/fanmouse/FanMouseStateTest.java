package net.runelite.client.plugins.microbot.fanmouse;

import net.runelite.api.Point;
import net.runelite.client.plugins.microbot.util.input.PointerState;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FanMouseStateTest
{
	private FanMouseState state;

	@Before
	public void setUp()
	{
		PointerState.reset();
		state = new FanMouseState();
		state.start();
	}

	@After
	public void tearDown()
	{
		state.stop();
		PointerState.reset();
	}

	@Test
	public void lastRealOrBotWriterWins()
	{
		PointerState.setFromReal(10, 20);
		assertPoint(10, 20);

		PointerState.setFromBot(30, 40);
		assertPoint(30, 40);

		PointerState.setFromReal(50, 60);
		assertPoint(50, 60);
	}

	@Test
	public void leavingCanvasKeepsLastVisiblePosition()
	{
		PointerState.setInside(10, 20);
		assertPoint(10, 20);

		PointerState.setOutside(-1, 20);
		assertPoint(10, 20);
	}

	@Test
	public void botCanMoveCursorWhileRealCursorIsOutside()
	{
		PointerState.setInside(10, 20);
		assertPoint(10, 20);
		PointerState.setOutside(-1, 20);

		PointerState.setFromBot(70, 80);
		assertPoint(70, 80);
	}

	private void assertPoint(int x, int y)
	{
		Point point = state.getDisplayPosition();
		assertEquals(x, point.getX());
		assertEquals(y, point.getY());
	}
}
