package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.BorderLayout;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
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
	public void replacesTheConsoleTextAreaAndRestoresBothInstances() throws Exception
	{
		JTextArea replacement = new JTextArea();
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start();
			clientUi.scrollPane.setViewportView(replacement);
		});
		SwingUtilities.invokeAndWait(() -> { });
		assertFalse(clientUi.textArea.getLineWrap());
		assertTrue(replacement.getLineWrap());
		assertTrue(replacement.getWrapStyleWord());
		SwingUtilities.invokeAndWait(controller::stop);
		assertFalse(replacement.getLineWrap());
		assertEquals(0, replacement.getPropertyChangeListeners("lineWrap").length);
	}

	@Test
	public void reactsToSettingChangesAndStopsEnforcingAfterDisable()
	{
		controller.start();
		clientUi.textArea.setLineWrap(false);
		clientUi.textArea.setWrapStyleWord(false);
		clientUi.scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS);
		assertTrue(clientUi.textArea.getLineWrap());
		assertTrue(clientUi.textArea.getWrapStyleWord());
		assertEquals(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER,
			clientUi.scrollPane.getHorizontalScrollBarPolicy());
		controller.stop();
		clientUi.textArea.setLineWrap(false);
		assertFalse(clientUi.textArea.getLineWrap());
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
