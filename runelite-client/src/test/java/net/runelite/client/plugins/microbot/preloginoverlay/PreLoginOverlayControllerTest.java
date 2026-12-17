package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.WindowEvent;
import java.awt.event.WindowStateListener;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.shortestpath.PathTileOverlay;
import net.runelite.client.plugins.microbot.shortestpath.ShortestPathPlugin;
import net.runelite.client.plugins.microbot.shortestpath.ShortestPathScript;
import net.runelite.client.ui.ContainableFrame;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.PreLoginOverlayRenderSupport;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PreLoginOverlayControllerTest
{
	private ClientThread clientThread;
	private Client client;
	private PreLoginOverlayRenderer renderer;
	private ScriptOverlayLocator locator;
	private DrawManager drawManager;
	private Canvas canvas;
	private ContainableFrame owner;
	private PreLoginOverlayWindow window;
	private PreLoginOverlayController controller;
	private final Queue<Runnable> clientTasks = new ArrayDeque<>();
	private final List<BufferedImage> publishedFrames = new ArrayList<>();
	private int windowsCreated;
	private int canvasWidth;
	private int canvasHeight;
	private boolean windowVisible;
	private GameState clientState = GameState.LOGIN_SCREEN;

	@Before
	public void setUp() throws Exception
	{
		clientThread = mock(ClientThread.class);
		client = mock(Client.class);
		locator = mock(ScriptOverlayLocator.class);
		drawManager = spy(new DrawManager());
		owner = mock(ContainableFrame.class);
		window = mock(PreLoginOverlayWindow.class);
		canvasWidth = 80;
		canvasHeight = 60;
		canvas = mock(Canvas.class);
		when(canvas.isShowing()).thenReturn(true);
		when(canvas.getWidth()).thenAnswer(invocation -> canvasWidth);
		when(canvas.getHeight()).thenAnswer(invocation -> canvasHeight);
		when(canvas.getLocationOnScreen()).thenReturn(new Point(10, 20));
		when(owner.isShowing()).thenReturn(true);
		when(client.getCanvas()).thenAnswer(invocation -> canvas);
		when(client.getGameState()).thenAnswer(invocation -> clientState);
		when(client.getRealDimensions()).thenAnswer(invocation -> new Dimension(canvas.getWidth(), canvas.getHeight()));
		when(client.getCanvasWidth()).thenAnswer(invocation -> canvas.getWidth());
		when(client.getCanvasHeight()).thenAnswer(invocation -> canvas.getHeight());
		when(client.isResized()).thenReturn(true);
		renderer = new PreLoginOverlayRenderer(client, new RuneLiteConfig() { },
			new PreLoginOverlayRenderSupport(mock(OverlayManager.class)));
		when(window.getOwner()).thenReturn(owner);
		when(window.isVisible()).thenAnswer(invocation -> windowVisible);
		doAnswer(invocation ->
		{
			windowVisible = true;
			return null;
		}).when(window).showFrame();
		doAnswer(invocation ->
		{
			windowVisible = invocation.getArgument(0);
			return null;
		}).when(window).setVisible(anyBoolean());
		doAnswer(invocation ->
		{
			windowVisible = false;
			return null;
		}).when(window).dispose();
		when(locator.findActiveScriptOverlays()).thenReturn(List.of());
		doAnswer(invocation ->
		{
			clientTasks.add(invocation.getArgument(0));
			return null;
		}).when(clientThread).invokeLater(any(Runnable.class));
		doAnswer(invocation ->
		{
			assertTrue("Frames must be published on the EDT", SwingUtilities.isEventDispatchThread());
			publishedFrames.add(invocation.getArgument(0));
			return null;
		}).when(window).setFrame(any(BufferedImage.class), any(), any());
		controller = new PreLoginOverlayController(clientThread, renderer, locator, drawManager,
			() -> owner, frame ->
			{
				assertSame(owner, frame);
				windowsCreated++;
				return window;
			});
	}

	@After
	public void tearDown() throws Exception
	{
		if (controller != null)
		{
			onEdt(controller::stop);
			drainEdt();
		}
	}

	@Test
	public void webWalkerWithoutUserScriptDoesNotRenderOrCreateWindow() throws Exception
	{
		ShortestPathPlugin service = mock(ShortestPathPlugin.class);
		ShortestPathScript serviceScript = mock(ShortestPathScript.class);
		when(serviceScript.isRunning()).thenReturn(true);
		Field field = ShortestPathPlugin.class.getDeclaredField("shortestPathScript");
		field.setAccessible(true);
		field.set(service, serviceScript);
		PathTileOverlay pathOverlay = mock(PathTileOverlay.class);
		when(pathOverlay.getPlugin()).thenReturn(service);
		when(pathOverlay.getPosition()).thenReturn(OverlayPosition.DYNAMIC);
		PluginManager plugins = mock(PluginManager.class);
		OverlayManager overlays = mock(OverlayManager.class);
		when(plugins.getPlugins()).thenReturn(List.of(service));
		when(plugins.isPluginActive(service)).thenReturn(true);
		when(overlays.getOverlays()).thenReturn(List.of(pathOverlay));
		locator = new ScriptOverlayLocator(plugins, overlays);
		locator.setPreferredScript(serviceScript);
		controller = new PreLoginOverlayController(clientThread, renderer, locator, drawManager,
			() -> owner, frame ->
			{
				windowsCreated++;
				return window;
			});

		startController();
		for (int i = 0; i < 10; i++)
		{
			gameFrame();
			runClientTask();
		}

		assertEquals(0, windowsCreated);
		assertTrue(clientTasks.isEmpty());
		assertTrue(publishedFrames.isEmpty());
		verify(clientThread, times(10)).invokeLater(any(Runnable.class));
		verify(pathOverlay, never()).render(any(Graphics2D.class));
		verify(window, never()).setFrame(any(BufferedImage.class), any(), any());
	}

	@Test
	public void emptyScriptCanvasDoesNotCreateWindowOrScheduleRendering() throws Exception
	{
		startController();
		for (int i = 0; i < 5; i++)
		{
			gameFrame();
			runClientTask();
		}

		assertEquals(0, windowsCreated);
		assertTrue(clientTasks.isEmpty());
		verify(clientThread, times(5)).invokeLater(any(Runnable.class));
		verify(window, never()).setFrame(any(BufferedImage.class), any(), any());
		verify(window, never()).showFrame();
	}

	@Test
	public void listensToGameFramesOnlyAndUnregistersIdempotently() throws Exception
	{
		useOverlay(new PaintingOverlay());
		onEdt(() ->
		{
			controller.start();
			controller.start();
		});
		controller.setGameState(GameState.LOGIN_SCREEN, canvas);
		drainEdt();
		assertTrue("Starting must not render independently of a game frame", clientTasks.isEmpty());
		verify(drawManager, times(1)).registerEveryFrameListener(any(Runnable.class));
		gameFrame();
		assertEquals(1, clientTasks.size());
		runClientTask();
		assertEquals(1, publishedFrames.size());

		onEdt(() ->
		{
			controller.stop();
			controller.stop();
		});
		verify(drawManager, atLeastOnce()).unregisterEveryFrameListener(any(Runnable.class));
		gameFrame();
		assertTrue(clientTasks.isEmpty());
		assertEquals(1, publishedFrames.size());
	}

	@Test
	public void coalescesFramesUntilThePreviousFrameIsPublished() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		onEdt(() ->
		{
			for (int i = 0; i < 10; i++)
			{
				drawManager.processDrawComplete(() -> null);
			}
		});
		drainEdt();
		assertEquals(1, clientTasks.size());
		gameFrame();
		assertEquals("Queued rendering must not accumulate", 1, clientTasks.size());
		runNextClientTask();
		assertEquals("Capture and EDT preparation schedule just one render", 1, clientTasks.size());
		gameFrame();
		assertEquals(1, clientTasks.size());

		// Hold the EDT for this deterministic interleaving: render finishes, another
		// game frame arrives, and only then can the queued publication run.
		onEdt(() ->
		{
			clientTasks.remove().run();
			drawManager.processDrawComplete(() -> null);
		});
		drainEdt();
		assertTrue("The publication stage must retain the in-flight token", clientTasks.isEmpty());
		assertEquals(1, overlay.renderCount);
		assertEquals(1, publishedFrames.size());

		gameFrame();
		assertEquals(1, clientTasks.size());
		runClientTask();
		assertEquals(2, overlay.renderCount);
	}

	@Test
	public void reusesTwoBuffersAndClearsOldPixelsBeforeReuse() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		runClientTask();
		BufferedImage first = publishedFrames.get(0);
		assertEquals(Color.RED.getRGB(), first.getRGB(5, 5));

		gameFrame();
		runClientTask();
		BufferedImage second = publishedFrames.get(1);
		assertNotSame("A displayed buffer must not be painted into", first, second);
		assertEquals("Rendering a back buffer must not change the displayed front", Color.RED.getRGB(), first.getRGB(5, 5));
		assertEquals(Color.BLUE.getRGB(), second.getRGB(20, 20));

		gameFrame();
		runClientTask();
		BufferedImage third = publishedFrames.get(2);
		assertSame("Steady-state rendering should reuse the old front buffer", first, third);
		assertEquals("A reused buffer must not retain previous overlay pixels", 0, third.getRGB(5, 5));
		assertEquals(Color.GREEN.getRGB(), third.getRGB(35, 35));
		assertEquals("The other displayed buffer is not cleared during reuse", Color.BLUE.getRGB(), second.getRGB(20, 20));
	}

	@Test
	public void failedFrameClearsOldCanvasAndCanRecoverOnNextFrame() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		runClientTask();
		assertTrue(windowVisible);
		clearInvocations(window);

		overlay.fail = true;
		gameFrame();
		runClientTask();
		assertFalse("A failed frame must not leave a frozen canvas visible", windowVisible);
		verify(window).clearFrame();
		assertEquals(1, publishedFrames.size());

		overlay.fail = false;
		gameFrame();
		runClientTask();
		assertTrue(windowVisible);
		assertEquals(2, publishedFrames.size());
		assertEquals(0, publishedFrames.get(1).getRGB(5, 5));
		assertEquals(Color.BLUE.getRGB(), publishedFrames.get(1).getRGB(20, 20));
	}

	@Test
	public void movingCanvasRepositionsVisibleFrameWithoutAnotherGameFrame() throws Exception
	{
		useOverlay(new PaintingOverlay());
		startController();
		gameFrame();
		runClientTask();
		ArgumentCaptor<ComponentListener> listener = ArgumentCaptor.forClass(ComponentListener.class);
		verify(canvas).addComponentListener(listener.capture());
		clearInvocations(window);

		when(canvas.getLocationOnScreen()).thenReturn(new Point(90, 100));
		onEdt(() -> listener.getValue().componentMoved(new ComponentEvent(canvas, ComponentEvent.COMPONENT_MOVED)));
		verify(window).positionAt(new Rectangle(90, 100, canvasWidth, canvasHeight));
		assertTrue(clientTasks.isEmpty());
		assertEquals(1, publishedFrames.size());
	}

	@Test
	public void minimizingHidesCanvasAndRestoringShowsItWithoutAnotherGameFrame() throws Exception
	{
		useOverlay(new PaintingOverlay());
		startController();
		gameFrame();
		runClientTask();
		ArgumentCaptor<WindowStateListener> listener = ArgumentCaptor.forClass(WindowStateListener.class);
		verify(owner).addWindowStateListener(listener.capture());

		when(owner.getExtendedState()).thenReturn(Frame.ICONIFIED);
		onEdt(() -> listener.getValue().windowStateChanged(
			new WindowEvent(owner, WindowEvent.WINDOW_STATE_CHANGED, Frame.NORMAL, Frame.ICONIFIED)));
		assertFalse(windowVisible);

		when(owner.getExtendedState()).thenReturn(Frame.NORMAL);
		onEdt(() -> listener.getValue().windowStateChanged(
			new WindowEvent(owner, WindowEvent.WINDOW_STATE_CHANGED, Frame.ICONIFIED, Frame.NORMAL)));
		assertTrue(windowVisible);
		assertTrue(clientTasks.isEmpty());
		assertEquals(1, publishedFrames.size());
	}

	@Test
	public void resizedCanvasRejectsOldFrameBeforePublication() throws Exception
	{
		useOverlay(new PaintingOverlay());
		startController();
		gameFrame();
		runNextClientTask();
		onEdt(() ->
		{
			clientTasks.remove().run();
			canvasWidth = 96;
			canvasHeight = 72;
		});
		drainEdt();
		assertTrue("A frame drawn at an obsolete size must not be published", publishedFrames.isEmpty());

		gameFrame();
		runClientTask();
		assertEquals(1, publishedFrames.size());
		assertEquals(96, publishedFrames.get(0).getWidth());
		assertEquals(72, publishedFrames.get(0).getHeight());
	}

	@Test
	public void loggingInDiscardsQueuedRenderAndLaterLoginScreenCanRenderAgain() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		controller.setGameState(GameState.LOGGED_IN, canvas);
		drainEdt();
		runClientTask();
		assertEquals(0, overlay.renderCount);
		assertTrue(publishedFrames.isEmpty());
		gameFrame();
		assertTrue(clientTasks.isEmpty());

		controller.setGameState(GameState.LOGIN_SCREEN, canvas);
		drainEdt();
		gameFrame();
		runClientTask();
		assertEquals(1, overlay.renderCount);
		assertEquals(1, publishedFrames.size());
	}

	@Test
	public void refreshInvalidatesOldFrameAndHidesWindowWhenScriptOverlayDisappears() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		runClientTask();
		assertEquals(1, publishedFrames.size());
		clearInvocations(window);

		gameFrame();
		when(locator.findActiveScriptOverlays()).thenReturn(List.of());
		controller.requestRefresh();
		drainEdt();
		runClientTask();
		assertEquals("An invalidated queued frame must not execute the old script", 1, overlay.renderCount);
		assertEquals(1, publishedFrames.size());
		gameFrame();
		runClientTask();
		assertTrue(clientTasks.isEmpty());
		assertEquals(1, windowsCreated);
		verify(window, never()).setFrame(any(BufferedImage.class), any(), any());
		verify(window, atLeastOnce()).setVisible(false);
	}

	@Test
	public void replacingCanvasRejectsFrameFromOldCanvas() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		Canvas replacement = mock(Canvas.class);
		when(replacement.isShowing()).thenReturn(true);
		when(replacement.getWidth()).thenReturn(110);
		when(replacement.getHeight()).thenReturn(70);
		when(replacement.getLocationOnScreen()).thenReturn(new Point(40, 50));
		canvas = replacement;
		controller.setGameState(GameState.LOGIN_SCREEN, replacement);
		drainEdt();
		runClientTask();
		assertEquals(0, overlay.renderCount);
		assertTrue(publishedFrames.isEmpty());

		gameFrame();
		runClientTask();
		assertEquals(1, publishedFrames.size());
		assertEquals(110, publishedFrames.get(0).getWidth());
		assertEquals(70, publishedFrames.get(0).getHeight());
	}

	@Test
	public void stopStartDoesNotReviveQueuedWorkOrReleaseANewerToken() throws Exception
	{
		PaintingOverlay overlay = new PaintingOverlay();
		useOverlay(overlay);
		startController();
		gameFrame();
		assertEquals(1, clientTasks.size());
		onEdt(() ->
		{
			controller.stop();
			controller.start();
		});
		controller.setGameState(GameState.LOGIN_SCREEN, canvas);
		drainEdt();
		gameFrame();
		assertEquals("A stale in-flight request must still occupy its token until it exits", 1, clientTasks.size());
		runClientTask();
		assertEquals(0, overlay.renderCount);
		assertTrue(publishedFrames.isEmpty());

		gameFrame();
		assertEquals(1, clientTasks.size());
		gameFrame();
		assertEquals(1, clientTasks.size());
		runClientTask();
		assertEquals(1, overlay.renderCount);
		assertEquals(1, publishedFrames.size());
	}

	@Test
	public void delayedStateAndRefreshFromPreviousRunCannotClearTheNewCanvas() throws Exception
	{
		useOverlay(new PaintingOverlay());
		startController();
		Runnable staleState = captureDeferredCallback(() -> controller.setGameState(GameState.LOGGED_IN, canvas));
		Runnable staleRefresh = captureDeferredCallback(controller::requestRefresh);
		onEdt(() ->
		{
			controller.stop();
			controller.start();
		});
		Canvas replacement = replacementCanvas();
		canvas = replacement;
		controller.setGameState(GameState.LOGIN_SCREEN, replacement);
		drainEdt();
		gameFrame();
		runClientTask();
		BufferedImage newFront = publishedFrames.get(0);
		assertEquals(Color.RED.getRGB(), newFront.getRGB(5, 5));
		clearInvocations(window);

		onEdt(() ->
		{
			staleState.run();
			staleRefresh.run();
		});
		verify(window, never()).clearFrame();
		verify(window, never()).dispose();
		verify(window, never()).setVisible(false);
		assertEquals(Color.RED.getRGB(), newFront.getRGB(5, 5));
		gameFrame();
		assertEquals("An old login callback must not disable the new run's rendering", 1, clientTasks.size());
		runClientTask();
		assertEquals(2, publishedFrames.size());
		assertEquals(108, publishedFrames.get(1).getWidth());
		assertEquals(74, publishedFrames.get(1).getHeight());
		assertNotSame("The new front remains owned by the window until swapped", newFront, publishedFrames.get(1));
	}

	private Canvas replacementCanvas()
	{
		Canvas replacement = mock(Canvas.class);
		when(replacement.isShowing()).thenReturn(true);
		when(replacement.getWidth()).thenReturn(108);
		when(replacement.getHeight()).thenReturn(74);
		when(replacement.getLocationOnScreen()).thenReturn(new Point(40, 50));
		return replacement;
	}

	private static Runnable captureDeferredCallback(Runnable schedule) throws Exception
	{
		AtomicReference<Runnable> callback = new AtomicReference<>();
		onEdt(() ->
		{
			try (MockedStatic<SwingUtilities> swing = mockStatic(SwingUtilities.class, invocation ->
			{
				if ("invokeLater".equals(invocation.getMethod().getName()))
				{
					callback.set(invocation.getArgument(0));
					return null;
				}
				return invocation.callRealMethod();
			}))
			{
				schedule.run();
			}
		});
		assertNotNull("The test must capture the asynchronous lifecycle callback", callback.get());
		return callback.get();
	}

	private void useOverlay(Overlay overlay)
	{
		when(locator.findActiveScriptOverlays()).thenReturn(List.of(overlay));
	}

	private void startController() throws Exception
	{
		onEdt(controller::start);
		controller.setGameState(GameState.LOGIN_SCREEN, canvas);
		drainEdt();
	}

	private void gameFrame() throws Exception
	{
		drawManager.processDrawComplete(() -> null);
		drainEdt();
	}

	private void runClientTask() throws Exception
	{
		runNextClientTask();
		if (!clientTasks.isEmpty())
		{
			runNextClientTask();
		}
		assertTrue("A frame must complete in at most two client-thread stages", clientTasks.isEmpty());
	}

	private void runNextClientTask() throws Exception
	{
		assertEquals("Expected exactly one client-thread request", 1, clientTasks.size());
		clientTasks.remove().run();
		drainEdt();
	}

	private static void drainEdt() throws Exception
	{
		onEdt(() -> { });
	}

	private static void onEdt(Runnable action) throws Exception
	{
		SwingUtilities.invokeAndWait(action);
	}

	private static final class PaintingOverlay extends Overlay
	{
		private int renderCount;
		private boolean fail;

		private PaintingOverlay()
		{
			setPosition(OverlayPosition.DYNAMIC);
		}

		@Override
		public Dimension render(Graphics2D graphics)
		{
			if (fail)
			{
				throw new IllegalStateException("Temporary render failure");
			}
			renderCount++;
			int coordinate = 5 + (renderCount - 1) * 15;
			graphics.setColor(renderCount == 1 ? Color.RED : renderCount == 2 ? Color.BLUE : Color.GREEN);
			graphics.fillRect(coordinate, coordinate, 3, 3);
			return new Dimension(40, 40);
		}
	}
}
