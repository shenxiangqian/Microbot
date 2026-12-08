package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import java.awt.BorderLayout;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.plaf.TextUI;
import javax.swing.text.BadLocationException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ConsoleLogColorControllerTest
{
	private FakeClientUi clientUi;
	private ConsoleLogColorRegistry registry;
	private ConsoleLogColorController controller;

	@Before
	public void setUp()
	{
		clientUi = new FakeClientUi();
		registry = new ConsoleLogColorRegistry();
		controller = new ConsoleLogColorController(clientUi, registry);
	}

	@After
	public void tearDown()
	{
		controller.stop();
	}

	@Test
	public void installsListenerAndRestoresOriginalUi()
		throws BadLocationException
	{
		TextUI originalUi = clientUi.textArea.getUI();
		controller.start();

		assertTrue(clientUi.textArea.getUI() instanceof ColoredConsoleTextAreaUI);
		registry.record("warning\n", Level.WARN);
		clientUi.textArea.getDocument().insertString(0, "warning\n", null);
		assertSame(Level.WARN, registry.segmentAt(0, 1).getLevel());
		clientUi.textArea.setText("");
		assertEquals(0, registry.pendingCount());

		controller.stop();
		assertSame(originalUi, clientUi.textArea.getUI());
	}

	private static final class FakeClientUi
	{
		private final JPanel consolePanel = new JPanel(new BorderLayout());
		private final JTextArea textArea = new JTextArea();

		private FakeClientUi()
		{
			textArea.setLineWrap(true);
			textArea.setWrapStyleWord(true);
			consolePanel.add(new JScrollPane(textArea), BorderLayout.CENTER);
		}
	}
}
