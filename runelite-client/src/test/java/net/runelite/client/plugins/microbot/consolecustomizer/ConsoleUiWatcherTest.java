package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Color;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ConsoleUiWatcherTest
{
	@Test
	public void documentAndPaintChangesDoNotRediscoverTheTree() throws Exception
	{
		ConsoleUiWatcher watcher = new ConsoleUiWatcher();
		JPanel root = new JPanel();
		JTextArea text = new JTextArea();
		root.add(text);
		AtomicInteger discovered = new AtomicInteger();
		SwingUtilities.invokeAndWait(() ->
		{
			watcher.start(() -> root, discovered::incrementAndGet);
			text.append("ordinary log entry\n");
			text.setForeground(Color.RED);
			text.repaint();
			root.revalidate();
		});
		drainEvents();
		assertEquals(1, discovered.get());
		SwingUtilities.invokeAndWait(watcher::stop);
	}

	@Test
	public void observesNewSubtreesAndRemovesListenersOnStop() throws Exception
	{
		ConsoleUiWatcher watcher = new ConsoleUiWatcher();
		JPanel root = new JPanel();
		JPanel replacement = new JPanel();
		AtomicInteger discovered = new AtomicInteger();
		SwingUtilities.invokeAndWait(() ->
		{
			watcher.start(() -> root, discovered::incrementAndGet);
			root.add(replacement);
		});
		drainEvents();
		assertEquals(2, discovered.get());
		SwingUtilities.invokeAndWait(() -> replacement.add(new JTextArea()));
		drainEvents();
		assertEquals(3, discovered.get());
		SwingUtilities.invokeAndWait(() ->
		{
			watcher.stop();
			assertEquals(0, root.getContainerListeners().length);
			assertEquals(0, replacement.getContainerListeners().length);
			replacement.add(new JPanel());
		});
		drainEvents();
		assertEquals(3, discovered.get());
	}

	@Test
	public void queuedChangesFromStoppedGenerationDoNotRunAfterRestart() throws Exception
	{
		ConsoleUiWatcher watcher = new ConsoleUiWatcher();
		JPanel oldRoot = new JPanel();
		JPanel newRoot = new JPanel();
		AtomicInteger oldChanges = new AtomicInteger();
		AtomicInteger newChanges = new AtomicInteger();
		SwingUtilities.invokeAndWait(() ->
		{
			watcher.start(() -> oldRoot, oldChanges::incrementAndGet);
			oldRoot.add(new JPanel());
			watcher.stop();
			watcher.start(() -> newRoot, newChanges::incrementAndGet);
		});
		drainEvents();
		assertEquals(1, oldChanges.get());
		assertEquals(1, newChanges.get());
		SwingUtilities.invokeAndWait(watcher::stop);
	}

	private static void drainEvents() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
