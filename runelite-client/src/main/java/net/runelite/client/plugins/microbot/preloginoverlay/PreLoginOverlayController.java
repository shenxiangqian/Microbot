/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

import java.awt.AlphaComposite;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.ContainableFrame;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayUtil;

@Slf4j
@Singleton
final class PreLoginOverlayController
{
	private static final int OVERLAY_REFRESH_INTERVAL_MS = 250;

	private final ClientThread clientThread;
	private final RuneLiteConfig runeLiteConfig;
	private final ScriptOverlayLocator overlayLocator;
	private final DrawManager drawManager;
	private final Supplier<ContainableFrame> frameSupplier;
	private final Function<ContainableFrame, PreLoginOverlayWindow> windowFactory;
	private final Runnable drawListener = this::onDrawComplete;
	private final AtomicReference<FrameRequest> pendingFrame = new AtomicReference<>();
	private final Set<Class<?>> warnedOverlays = Collections.synchronizedSet(new HashSet<>());

	private volatile Canvas canvas;
	private PreLoginOverlayWindow overlayWindow;
	private volatile GameState gameState = GameState.UNKNOWN;
	private volatile boolean running;
	private volatile long generation;
	private volatile long lifecycleGeneration;
	private boolean refreshRequested = true;
	private long nextOverlayRefresh;
	private List<Overlay> cachedOverlays = Collections.emptyList();
	// Only the EDT exchanges buffers. The client thread exclusively owns the leased back buffer.
	private BufferedImage frontBuffer;
	private BufferedImage spareBuffer;

	@Inject
	PreLoginOverlayController(
		ClientThread clientThread,
		RuneLiteConfig runeLiteConfig,
		ScriptOverlayLocator overlayLocator,
		DrawManager drawManager)
	{
		this(clientThread, runeLiteConfig, overlayLocator, drawManager,
			ClientUI::getFrame, PreLoginOverlayWindow::new);
	}

	PreLoginOverlayController(
		ClientThread clientThread,
		RuneLiteConfig runeLiteConfig,
		ScriptOverlayLocator overlayLocator,
		DrawManager drawManager,
		Supplier<ContainableFrame> frameSupplier,
		Function<ContainableFrame, PreLoginOverlayWindow> windowFactory)
	{
		this.clientThread = clientThread;
		this.runeLiteConfig = runeLiteConfig;
		this.overlayLocator = overlayLocator;
		this.drawManager = drawManager;
		this.frameSupplier = frameSupplier;
		this.windowFactory = windowFactory;
	}

	void start()
	{
		assert SwingUtilities.isEventDispatchThread();
		if (running)
		{
			return;
		}
		generation++;
		running = true;
		refreshRequested = true;
		drawManager.registerEveryFrameListener(drawListener);
	}

	void stop()
	{
		assert SwingUtilities.isEventDispatchThread();
		running = false;
		generation++;
		lifecycleGeneration++;
		drawManager.unregisterEveryFrameListener(drawListener);
		warnedOverlays.clear();
		cachedOverlays = Collections.emptyList();
		nextOverlayRefresh = 0L;
		canvas = null;
		disposeWindow();
	}

	void setGameState(GameState state, Canvas currentCanvas)
	{
		long lifecycle = lifecycleGeneration;
		SwingUtilities.invokeLater(() ->
		{
			if (!running || lifecycle != lifecycleGeneration)
			{
				return;
			}
			generation++;
			gameState = state == null ? GameState.UNKNOWN : state;
			if (currentCanvas != canvas)
			{
				canvas = currentCanvas;
				disposeWindow();
			}
			refreshRequested = true;
			cachedOverlays = Collections.emptyList();
			hideWindow();
		});
	}

	void requestRefresh()
	{
		long lifecycle = lifecycleGeneration;
		SwingUtilities.invokeLater(() ->
		{
			if (!running || lifecycle != lifecycleGeneration)
			{
				return;
			}
			generation++;
			refreshRequested = true;
			cachedOverlays = Collections.emptyList();
			hideWindow();
		});
	}

	private void onDrawComplete()
	{
		if (!running || !shouldRender(gameState))
		{
			return;
		}

		FrameRequest request = new FrameRequest(generation);
		if (pendingFrame.compareAndSet(null, request))
		{
			SwingUtilities.invokeLater(() -> prepareFrame(request));
		}
	}

	private void prepareFrame(FrameRequest request)
	{
		assert SwingUtilities.isEventDispatchThread();
		boolean submitted = false;
		try
		{
			if (!isCurrent(request))
			{
				return;
			}
			if (canvas == null || !canvas.isShowing())
			{
				hideWindow();
				return;
			}

			long now = System.currentTimeMillis();
			if (refreshRequested || now >= nextOverlayRefresh)
			{
				cachedOverlays = overlayLocator.findActiveScriptOverlays();
				refreshRequested = false;
				nextOverlayRefresh = now + OVERLAY_REFRESH_INTERVAL_MS;
			}
			if (cachedOverlays.isEmpty())
			{
				hideWindow();
				return;
			}

			int width = canvas.getWidth();
			int height = canvas.getHeight();
			if (width <= 0 || height <= 0 || !installOrPositionWindow())
			{
				hideWindow();
				return;
			}
			if (frontBuffer != null && !hasSize(frontBuffer, width, height))
			{
				clearBuffers();
			}
			request.canvas = canvas;
			request.overlays = cachedOverlays;
			request.image = spareBuffer != null && hasSize(spareBuffer, width, height)
				? spareBuffer
				: new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
			spareBuffer = null;
			clientThread.invokeLater(() -> renderFrame(request));
			submitted = true;
		}
		finally
		{
			if (!submitted)
			{
				pendingFrame.compareAndSet(request, null);
			}
		}
	}

	private void renderFrame(FrameRequest request)
	{
		boolean rendered = false;
		try
		{
			if (!isCurrent(request) || !matchesCanvas(request))
			{
				return;
			}

			BufferedImage frame = request.image;
			Graphics2D graphics = frame.createGraphics();
			try
			{
				graphics.setComposite(AlphaComposite.Clear);
				graphics.fillRect(0, 0, frame.getWidth(), frame.getHeight());
				graphics.setComposite(AlphaComposite.SrcOver);
				OverlayUtil.setGraphicProperties(graphics);
				graphics.setFont(runeLiteConfig.dynamicOverlayFont().getFont());
				graphics.setClip(0, 0, frame.getWidth(), frame.getHeight());
				for (Overlay overlay : request.overlays)
				{
					renderOverlay(overlay, graphics);
				}
			}
			finally
			{
				graphics.dispose();
			}
			rendered = true;
		}
		finally
		{
			boolean ready = rendered;
			SwingUtilities.invokeLater(() -> completeFrame(request, ready));
		}
	}

	private void completeFrame(FrameRequest request, boolean rendered)
	{
		assert SwingUtilities.isEventDispatchThread();
		try
		{
			if (!isCurrent(request))
			{
				return;
			}
			if (!matchesCanvas(request) || !request.canvas.isShowing())
			{
				hideWindow();
				return;
			}
			if (!rendered || !installOrPositionWindow())
			{
				return;
			}

			// Painting also runs on the EDT, so the former front is safe to lease only after this swap.
			overlayWindow.setFrame(request.image);
			spareBuffer = frontBuffer;
			frontBuffer = request.image;
		}
		finally
		{
			pendingFrame.compareAndSet(request, null);
		}
	}

	private boolean isCurrent(FrameRequest request)
	{
		return running && shouldRender(gameState) && request.generation == generation;
	}

	private boolean matchesCanvas(FrameRequest request)
	{
		return canvas == request.canvas
			&& hasSize(request.image, request.canvas.getWidth(), request.canvas.getHeight());
	}

	private static boolean hasSize(BufferedImage image, int width, int height)
	{
		return image.getWidth() == width && image.getHeight() == height;
	}

	private void renderOverlay(Overlay overlay, Graphics2D graphics)
	{
		Graphics2D overlayGraphics = (Graphics2D) graphics.create();
		try
		{
			Rectangle bounds = overlay.getBounds();
			Point location = overlay.getPreferredLocation();
			int x = location == null ? bounds.x : location.x;
			int y = location == null ? bounds.y : location.y;
			overlayGraphics.translate(x, y);
			bounds.setLocation(x, y);
			if (overlay.getPreferredSize() != null)
			{
				bounds.setSize(overlay.getPreferredSize());
			}

			Dimension dimension = overlay.render(overlayGraphics);
			if (dimension == null)
			{
				bounds.setSize(0, 0);
			}
			else
			{
				bounds.setSize(dimension);
			}
			warnedOverlays.remove(overlay.getClass());
		}
		catch (RuntimeException ex)
		{
			if (warnedOverlays.add(overlay.getClass()))
			{
				log.debug(
					"Skipping pre-login canvas for {} until its data is available",
					overlay.getClass().getSimpleName());
			}
		}
		finally
		{
			overlayGraphics.dispose();
		}
	}

	private boolean installOrPositionWindow()
	{
		ContainableFrame frame = frameSupplier.get();
		if (frame == null || canvas == null)
		{
			return false;
		}

		if (overlayWindow == null || overlayWindow.getOwner() != frame)
		{
			disposeWindow();
			overlayWindow = windowFactory.apply(frame);
		}

		try
		{
			Point location = canvas.getLocationOnScreen();
			Rectangle bounds = new Rectangle(
				location.x,
				location.y,
				canvas.getWidth(),
				canvas.getHeight());
			if (bounds.width <= 0 || bounds.height <= 0)
			{
				return false;
			}
			overlayWindow.showAt(bounds);
			return true;
		}
		catch (IllegalComponentStateException ex)
		{
			hideWindow();
			return false;
		}
	}

	private void hideWindow()
	{
		clearBuffers();
		if (overlayWindow != null)
		{
			if (overlayWindow.isVisible())
			{
				overlayWindow.setVisible(false);
			}
		}
	}

	private void clearBuffers()
	{
		frontBuffer = null;
		spareBuffer = null;
		if (overlayWindow != null)
		{
			overlayWindow.clearFrame();
		}
	}

	private void disposeWindow()
	{
		clearBuffers();
		if (overlayWindow != null)
		{
			overlayWindow.dispose();
			overlayWindow = null;
		}
	}

	private static final class FrameRequest
	{
		private final long generation;
		private Canvas canvas;
		private List<Overlay> overlays;
		private BufferedImage image;

		private FrameRequest(long generation)
		{
			this.generation = generation;
		}
	}

	static boolean shouldRender(GameState state)
	{
		return state != null
			&& state != GameState.UNKNOWN
			&& state != GameState.STARTING
			&& state != GameState.LOGGED_IN;
	}
}
