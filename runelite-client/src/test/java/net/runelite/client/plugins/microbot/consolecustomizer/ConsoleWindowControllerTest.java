package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Frame;
import java.awt.Rectangle;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ContainableFrame;
import org.junit.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ConsoleWindowControllerTest
{
	@Test
	public void capturesBoundsBeforeUpstreamToggleAndRestoresAfterHide() throws Exception
	{
		verifyHideRestore(false);
	}

	@Test
	public void stoppingCancelsQueuedHeightRestoration() throws Exception
	{
		verifyHideRestore(true);
	}

	@Test
	public void replacingHideButtonInTheSameFramePreservesOriginalBounds() throws Exception
	{
		verifyButtonReplacement(false, false);
	}

	@Test
	public void temporarilyMissingButtonInTheSameFramePreservesOriginalBounds() throws Exception
	{
		verifyButtonReplacement(true, false);
	}

	@Test
	public void replacingTheFrameDiscardsTheOtherFramesOriginalBounds() throws Exception
	{
		verifyButtonReplacement(true, true);
	}

	@Test
	public void queuedRestorationCannotResizeADifferentFrame() throws Exception
	{
		ContainableFrame frame = mock(ContainableFrame.class);
		ContainableFrame replacement = mock(ContainableFrame.class);
		Rectangle original = new Rectangle(10, 20, 800, 600);
		when(frame.getExtendedState()).thenReturn(Frame.NORMAL);
		when(frame.getBounds()).thenReturn(original);
		AtomicReference<ContainableFrame> currentFrame = new AtomicReference<>(frame);
		JPanel root = new JPanel();
		JButton button = toggle("Show console", frame);
		root.add(button);
		ConsoleWindowController controller = new ConsoleWindowController(currentFrame::get, () -> root);
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start();
			button.doClick(0);
			button.doClick(0);
			currentFrame.set(replacement);
		});
		SwingUtilities.invokeAndWait(() -> { });
		verify(frame, never()).setBounds(original);
		verify(replacement, never()).setBounds(original);
		SwingUtilities.invokeAndWait(controller::stop);
	}

	private static void verifyHideRestore(boolean stopBeforeRestore) throws Exception
	{
		ContainableFrame frame = mock(ContainableFrame.class);
		Rectangle originalBounds = new Rectangle(10, 20, 800, 600);
		JButton toggle = toggle("Show console", frame);
		JPanel root = new JPanel();
		root.add(toggle);
		when(frame.getExtendedState()).thenReturn(Frame.NORMAL);
		when(frame.getBounds()).thenReturn(originalBounds);
		ConsoleWindowController controller = new ConsoleWindowController(() -> frame, () -> root);
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start();
			toggle.doClick(0);
			toggle.doClick(0);
			if (stopBeforeRestore)
			{
				controller.stop();
			}
		});
		SwingUtilities.invokeAndWait(() -> { });
		if (stopBeforeRestore)
		{
			verify(frame, never()).setBounds(originalBounds);
		}
		else
		{
			verify(frame).setBounds(originalBounds);
		}
		SwingUtilities.invokeAndWait(controller::stop);
	}

	private static void verifyButtonReplacement(boolean temporarilyMissing, boolean replaceFrame) throws Exception
	{
		ContainableFrame frame = mock(ContainableFrame.class);
		ContainableFrame replacementFrame = mock(ContainableFrame.class);
		Rectangle original = new Rectangle(10, 20, 800, 600);
		when(frame.getExtendedState()).thenReturn(Frame.NORMAL);
		when(replacementFrame.getExtendedState()).thenReturn(Frame.NORMAL);
		when(frame.getBounds()).thenReturn(original);
		JPanel root = new JPanel();
		JButton initial = toggle("Show console", frame);
		JButton replacement = toggle("Hide console", replacementFrame);
		root.add(initial);
		AtomicReference<ContainableFrame> currentFrame = new AtomicReference<>(frame);
		ConsoleWindowController controller = new ConsoleWindowController(currentFrame::get, () -> root);
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start();
			initial.doClick(0);
			root.remove(initial);
			if (!temporarilyMissing)
			{
				root.add(replacement);
			}
		});
		SwingUtilities.invokeAndWait(() -> { });
		if (temporarilyMissing)
		{
			SwingUtilities.invokeAndWait(() ->
			{
				if (replaceFrame)
				{
					currentFrame.set(replacementFrame);
				}
				root.add(replacement);
			});
			SwingUtilities.invokeAndWait(() -> { });
		}
		SwingUtilities.invokeAndWait(() -> replacement.doClick(0));
		SwingUtilities.invokeAndWait(() -> { });
		if (replaceFrame)
		{
			verify(frame, never()).setBounds(original);
			verify(replacementFrame, never()).setBounds(original);
		}
		else
		{
			verify(frame).setBounds(original);
		}
		SwingUtilities.invokeAndWait(controller::stop);
	}

	private static JButton toggle(String tooltip, ContainableFrame frame)
	{
		JButton button = new JButton();
		button.setToolTipText(tooltip);
		// Model ClientUI's listener. The subsequently installed listener must capture the old bounds first.
		button.addActionListener(event ->
		{
			if ("Show console".equals(button.getToolTipText()))
			{
				when(frame.getBounds()).thenReturn(new Rectangle(10, 20, 800, 760));
				button.setToolTipText("Hide console");
			}
			else
			{
				button.setToolTipText("Show console");
			}
		});
		return button;
	}
}
