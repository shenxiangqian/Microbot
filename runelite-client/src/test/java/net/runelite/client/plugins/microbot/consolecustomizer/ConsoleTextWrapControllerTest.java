package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.BorderLayout;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ConsoleTextWrapControllerTest
{
	private FakeClientUi clientUi;
	private ConsoleTextWrapController controller;

	@Before
	public void setUp()
	{
		clientUi = new FakeClientUi();
		controller = new ConsoleTextWrapController(clientUi);
	}

	@After
	public void tearDown()
	{
		controller.stop();
	}

	@Test
	public void enablesWrappingAndRemovesHorizontalScrollBar()
	{
		controller.start();

		assertTrue(clientUi.textArea.getLineWrap());
		assertTrue(clientUi.textArea.getWrapStyleWord());
		assertEquals(
			JScrollPane.HORIZONTAL_SCROLLBAR_NEVER,
			clientUi.scrollPane.getHorizontalScrollBarPolicy());
	}

	@Test
	public void restoresOriginalTextAndScrollSettings()
	{
		int originalPolicy = clientUi.scrollPane.getHorizontalScrollBarPolicy();
		controller.start();
		controller.stop();

		assertFalse(clientUi.textArea.getLineWrap());
		assertFalse(clientUi.textArea.getWrapStyleWord());
		assertEquals(
			originalPolicy,
			clientUi.scrollPane.getHorizontalScrollBarPolicy());
	}

	@Test
	public void findsTextAreaThroughScrollPaneHierarchy()
	{
		assertSame(
			clientUi.textArea,
			ConsoleTextWrapController.findTextArea(clientUi.consolePanel));
	}

	private static final class FakeClientUi
	{
		private final JPanel consolePanel = new JPanel(new BorderLayout());
		private final JTextArea textArea = new JTextArea();
		private final JScrollPane scrollPane = new JScrollPane(textArea);

		private FakeClientUi()
		{
			textArea.setLineWrap(false);
			textArea.setWrapStyleWord(false);
			consolePanel.add(scrollPane, BorderLayout.CENTER);
		}
	}
}
