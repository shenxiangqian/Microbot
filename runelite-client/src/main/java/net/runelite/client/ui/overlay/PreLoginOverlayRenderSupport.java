/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.ui.overlay;

import java.awt.Point;
import java.util.Comparator;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Package bridge for the pre-login renderer to reuse RuneLite's dynamic-overlay
 * origin conversion and ordering without changing the existing renderer.
 */
@Singleton
public final class PreLoginOverlayRenderSupport
{
	private final OverlayManager overlayManager;

	@Inject
	public PreLoginOverlayRenderSupport(OverlayManager overlayManager)
	{
		this.overlayManager = overlayManager;
	}

	public Point getAbsoluteLocation(Overlay overlay)
	{
		Point location = new Point(overlay.getBounds().getLocation());
		Point preferredLocation = overlay.getPreferredLocation();
		if (preferredLocation != null)
		{
			overlayManager.computeAbsolutePosition(
				overlay.getOrigin(), overlay.getOriginX(), overlay.getOriginY(), preferredLocation, location);
		}
		return location;
	}

	public static void sortByOverlayPriority(List<Overlay> overlays)
	{
		overlays.sort(Comparator.comparing(Overlay::getLayer).thenComparing(OverlayManager.OVERLAY_COMPARATOR));
	}
}
