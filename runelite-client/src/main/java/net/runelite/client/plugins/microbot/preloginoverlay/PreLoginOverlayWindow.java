/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.preloginoverlay;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinUser;
import java.awt.Color;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.image.BufferedImage;
import javax.swing.JWindow;

final class PreLoginOverlayWindow extends JWindow
{
	private static final int WS_EX_NOACTIVATE = 0x08000000;
	private static final int WS_EX_TOOLWINDOW = 0x00000080;
	private static final int CLICK_THROUGH_STYLES =
		WinUser.WS_EX_LAYERED
			| WinUser.WS_EX_TRANSPARENT
			| WS_EX_NOACTIVATE
			| WS_EX_TOOLWINDOW;

	private final PreLoginOverlayPane overlayPane = new PreLoginOverlayPane();
	private boolean nativeStylesApplied;

	PreLoginOverlayWindow(Window owner)
	{
		super(owner);
		setBackground(new Color(0, 0, 0, 0));
		setFocusableWindowState(false);
		setAutoRequestFocus(false);
		setType(Type.UTILITY);
		setContentPane(overlayPane);
	}

	void showAt(Rectangle bounds)
	{
		if (!bounds.equals(getBounds()))
		{
			setBounds(bounds);
		}
		if (!isVisible())
		{
			setVisible(true);
		}
		applyNativeClickThrough();
	}

	void setFrame(BufferedImage frame)
	{
		overlayPane.setFrame(frame);
	}

	void clearFrame()
	{
		overlayPane.clearFrame();
	}

	private void applyNativeClickThrough()
	{
		if (nativeStylesApplied || !Platform.isWindows() || !isDisplayable())
		{
			return;
		}

		HWND window = new HWND(Native.getComponentPointer(this));
		int styles = User32.INSTANCE.GetWindowLong(window, WinUser.GWL_EXSTYLE);
		User32.INSTANCE.SetWindowLong(
			window,
			WinUser.GWL_EXSTYLE,
			styles | CLICK_THROUGH_STYLES);
		nativeStylesApplied = true;
	}
}
