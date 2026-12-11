package net.runelite.client.plugins.microbot.util.input;

import java.awt.Canvas;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.util.mouse.BotEventGuard;
import net.runelite.client.plugins.microbot.util.mouse.VirtualMouse;
import net.runelite.client.plugins.microbot.util.mouse.naturalmouse.NaturalMouse;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A guarded click asks its guard on the dispatching thread, right before the press, and presses only on true. */
public class VirtualMouseGuardedClickTest
{
	private final AtomicInteger presses = new AtomicInteger();
	private final AtomicInteger asked = new AtomicInteger();
	private Object previousClient;
	private Object previousNaturalMouse;
	private Client client;

	@Before
	public void before() throws Exception
	{
		Canvas canvas = new Canvas();
		canvas.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				if (BotEventGuard.isSynthetic())
				{
					presses.incrementAndGet();
				}
			}
		});
		client = mock(Client.class);
		when(client.getCanvas()).thenReturn(canvas);
		when(client.isClientThread()).thenReturn(false);
		when(client.isStretchedEnabled()).thenReturn(false);
		previousClient = swapStatic("client", client);
		previousNaturalMouse = swapStatic("naturalMouse", null);
		PointerState.reset();
		InputArbiter.resetForTest();
		AwtEmitter.resetHeldButtonsForTest();
	}

	@After
	public void after() throws Exception
	{
		swapStatic("client", previousClient);
		swapStatic("naturalMouse", previousNaturalMouse);
		PointerState.reset();
		InputArbiter.resetForTest();
		AwtEmitter.resetHeldButtonsForTest();
		while (BotEventGuard.isSynthetic())
		{
			BotEventGuard.end();
		}
	}

	@Test(timeout = 10_000)
	public void guardFalseSendsNoPress()
	{
		new VirtualMouse().click(new Point(100, 50), () -> asked.incrementAndGet() < 0);
		assertEquals(1, asked.get());
		assertEquals(0, presses.get());
	}

	@Test(timeout = 10_000)
	public void guardTruePressesOnce()
	{
		new VirtualMouse().click(new Point(100, 50), () -> asked.incrementAndGet() > 0);
		assertEquals(1, asked.get());
		assertEquals(1, presses.get());
	}

	@Test(timeout = 10_000)
	public void aQueuedClickRechecksItsGuardAfterTravelOnTheGestureThread() throws Exception
	{
		when(client.isClientThread()).thenAnswer(invocation -> Thread.currentThread() == requestingThread);
		requestingThread = Thread.currentThread();
		CountDownLatch moving = new CountDownLatch(1);
		CountDownLatch finishTravel = new CountDownLatch(1);
		CountDownLatch checked = new CountDownLatch(1);
		AtomicBoolean valid = new AtomicBoolean(true);
		AtomicReference<Thread> travelThread = new AtomicReference<>();
		AtomicReference<Thread> guardThread = new AtomicReference<>();
		NaturalMouse naturalMouse = mock(NaturalMouse.class);
		doAnswer(invocation -> {
			travelThread.set(Thread.currentThread());
			moving.countDown();
			assertTrue("travel was not released", finishTravel.await(3, TimeUnit.SECONDS));
			return null;
		}).when(naturalMouse).moveTo(anyInt(), anyInt());
		swapStatic("naturalMouse", naturalMouse);
		VirtualMouse mouse = new VirtualMouse();
		try
		{
			mouse.click(new Point(100, 50), () -> {
				asked.incrementAndGet();
				guardThread.set(Thread.currentThread());
				checked.countDown();
				return valid.get();
			});
			assertTrue("queued travel never started", moving.await(3, TimeUnit.SECONDS));
			valid.set(false);
			finishTravel.countDown();
			assertTrue("guard was not checked", checked.await(3, TimeUnit.SECONDS));
			assertSame(travelThread.get(), guardThread.get());
			assertEquals(1, asked.get());
			assertEquals(0, presses.get());
		}
		finally
		{
			finishTravel.countDown();
			mouse.shutdown();
			Field executorField = VirtualMouse.class.getDeclaredField("scheduledExecutorService");
			executorField.setAccessible(true);
			assertTrue("gesture worker did not stop", ((ExecutorService) executorField.get(mouse)).awaitTermination(3, TimeUnit.SECONDS));
		}
	}

	private Thread requestingThread;

	private static Object swapStatic(String name, Object value) throws Exception
	{
		Field field = Microbot.class.getDeclaredField(name);
		field.setAccessible(true);
		Object previous = field.get(null);
		field.set(null, value);
		return previous;
	}
}
