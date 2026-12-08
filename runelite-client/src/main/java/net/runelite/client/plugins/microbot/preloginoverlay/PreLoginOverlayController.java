/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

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
import java.util.concurrent.atomic.AtomicBoolean;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.GameState;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.ContainableFrame;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayUtil;

@Slf4j
@Singleton
final class PreLoginOverlayController
{
	private static final int FRAME_INTERVAL_MS = 33;
	private static final int OVERLAY_REFRESH_INTERVAL_MS = 250;

	private final ClientThread clientThread;
	private final RuneLiteConfig runeLiteConfig;
	private final ScriptOverlayLocator overlayLocator;
	private final AtomicBoolean renderPending = new AtomicBoolean();
	private final Set<Class<?>> warnedOverlays = Collections.synchronizedSet(new HashSet<>());

	private Timer frameTimer;
	private volatile Canvas canvas;
	private PreLoginOverlayWindow overlayWindow;
	private volatile GameState gameState = GameState.UNKNOWN;
	private volatile boolean running;
	private boolean refreshRequested = true;
	private long nextOverlayRefresh;
	private List<Overlay> cachedOverlays = Collections.emptyList();

	@Inject
	PreLoginOverlayController(
		ClientThread clientThread,
		RuneLiteConfig runeLiteConfig,
		ScriptOverlayLocator overlayLocator)
	{
		this.clientThread = clientThread;
		this.runeLiteConfig = runeLiteConfig;
		this.overlayLocator = overlayLocator;
	}

	void start()
	{
		assert SwingUtilities.isEventDispatchThread();
		if (running)
		{
			return;
		}
		running = true;
		refreshRequested = true;
		if (frameTimer == null)
		{
			frameTimer = new Timer(FRAME_INTERVAL_MS, event -> tick());
			frameTimer.setRepeats(true);
		}
		frameTimer.start();
		tick();
	}

	void stop()
	{
		assert SwingUtilities.isEventDispatchThread();
		running = false;
		if (frameTimer != null)
		{
			frameTimer.stop();
			frameTimer = null;
		}
		renderPending.set(false);
		warnedOverlays.clear();
		cachedOverlays = Collections.emptyList();
		nextOverlayRefresh = 0L;
		disposeWindow();
	}

	void setGameState(GameState state, Canvas currentCanvas)
	{
		SwingUtilities.invokeLater(() ->
		{
			gameState = state == null ? GameState.UNKNOWN : state;
			if (currentCanvas != null && currentCanvas != canvas)
			{
				canvas = currentCanvas;
				disposeWindow();
			}
			refreshRequested = true;
			if (gameState == GameState.LOGGED_IN)
			{
				hideWindow();
			}
		});
	}

	void requestRefresh()
	{
		SwingUtilities.invokeLater(() -> refreshRequested = true);
	}

	private void tick()
	{
		assert SwingUtilities.isEventDispatchThread();
		if (!running || !shouldRender(gameState) || canvas == null || !canvas.isShowing())
		{
			hideWindow();
			return;
		}

		if (!installOrPositionWindow())
		{
			return;
		}

		if (!renderPending.compareAndSet(false, true))
		{
			return;
		}

		long now = System.currentTimeMillis();
		if (refreshRequested || now >= nextOverlayRefresh)
		{
			cachedOverlays = overlayLocator.findActiveScriptOverlays();
			refreshRequested = false;
			nextOverlayRefresh = now + OVERLAY_REFRESH_INTERVAL_MS;
		}
		List<Overlay> overlays = cachedOverlays;
		clientThread.invokeLater(() -> renderFrame(overlays));
	}

	private void renderFrame(List<Overlay> overlays)
	{
		try
		{
			if (!running || !shouldRender(gameState))
			{
				return;
			}

			int width = canvas == null ? 0 : canvas.getWidth();
			int height = canvas == null ? 0 : canvas.getHeight();
			if (width <= 0 || height <= 0)
			{
				return;
			}

			BufferedImage frame = new BufferedImage(
				width,
				height,
				BufferedImage.TYPE_INT_ARGB);
			Graphics2D graphics = frame.createGraphics();
			try
			{
				OverlayUtil.setGraphicProperties(graphics);
				graphics.setFont(runeLiteConfig.dynamicOverlayFont().getFont());
				graphics.setClip(0, 0, width, height);
				for (Overlay overlay : overlays)
				{
					renderOverlay(overlay, graphics);
				}
			}
			finally
			{
				graphics.dispose();
			}

			SwingUtilities.invokeLater(() ->
			{
				if (running
					&& shouldRender(gameState)
					&& overlayWindow != null)
				{
					overlayWindow.setFrame(frame);
				}
			});
		}
		finally
		{
			renderPending.set(false);
		}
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
		ContainableFrame frame = ClientUI.getFrame();
		if (frame == null || canvas == null)
		{
			return false;
		}

		if (overlayWindow == null || overlayWindow.getOwner() != frame)
		{
			disposeWindow();
			overlayWindow = new PreLoginOverlayWindow(frame);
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
		if (overlayWindow != null)
		{
			overlayWindow.clearFrame();
			overlayWindow.setVisible(false);
		}
	}

	private void disposeWindow()
	{
		if (overlayWindow != null)
		{
			overlayWindow.clearFrame();
			overlayWindow.dispose();
			overlayWindow = null;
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
