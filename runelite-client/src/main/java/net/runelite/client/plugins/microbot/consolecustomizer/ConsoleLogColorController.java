/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Component;
import java.beans.PropertyChangeListener;
import java.lang.reflect.Field;
import java.util.Objects;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.JTextArea;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.plaf.TextUI;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.ClientUI;

@Slf4j
@Singleton
final class ConsoleLogColorController
{
	private static final String CONSOLE_PANEL_FIELD = "consolePanel";

	private final Object clientUi;
	private final ConsoleLogColorRegistry colorRegistry;
	private final ConsoleUiWatcher uiWatcher = new ConsoleUiWatcher();
	private final PropertyChangeListener textAreaListener = event -> refresh();
	private JTextArea textArea;
	private Document document;
	private DocumentListener documentListener;
	private TextUI originalUi;
	private ColoredConsoleTextAreaUI coloredUi;
	private boolean reflectionWarningLogged;
	private boolean running;
	private boolean applying;

	@Inject
	ConsoleLogColorController(
		ClientUI clientUi,
		ConsoleLogColorRegistry colorRegistry)
	{
		this((Object) clientUi, colorRegistry);
	}

	ConsoleLogColorController(
		Object clientUi,
		ConsoleLogColorRegistry colorRegistry)
	{
		this.clientUi = Objects.requireNonNull(clientUi);
		this.colorRegistry = Objects.requireNonNull(colorRegistry);
	}

	void start()
	{
		if (!running)
		{
			running = true;
			colorRegistry.reset();
			uiWatcher.start(this::findConsolePanel, this::refresh);
		}
	}

	void stop()
	{
		running = false;
		uiWatcher.stop();
		restoreCurrent();
		colorRegistry.reset();
	}

	void refresh()
	{
		if (!running || applying)
		{
			return;
		}
		applying = true;
		try
		{
			Object consolePanel = readField(clientUi, CONSOLE_PANEL_FIELD);
			if (!(consolePanel instanceof Component))
			{
				restoreCurrent();
				return;
			}

			JTextArea foundTextArea = ConsoleTextWrapController.findTextArea(
				(Component) consolePanel);
			if (foundTextArea == null)
			{
				restoreCurrent();
				return;
			}

			if (foundTextArea != textArea
				|| foundTextArea.getDocument() != document)
			{
				restoreCurrent();
				install(foundTextArea);
			}
			else if (textArea.getUI() != coloredUi)
			{
				originalUi = textArea.getUI();
				coloredUi = new ColoredConsoleTextAreaUI(colorRegistry);
				textArea.setUI(coloredUi);
			}
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			if (!reflectionWarningLogged)
			{
				reflectionWarningLogged = true;
				log.warn("Unable to color the embedded console log", ex);
			}
		}
		finally
		{
			applying = false;
		}
	}

	private Component findConsolePanel()
	{
		try
		{
			Object panel = readField(clientUi, CONSOLE_PANEL_FIELD);
			return panel instanceof Component ? (Component) panel : null;
		}
		catch (ReflectiveOperationException ex)
		{
			return null;
		}
	}

	private void install(JTextArea foundTextArea)
	{
		colorRegistry.reset();
		textArea = foundTextArea;
		document = textArea.getDocument();
		originalUi = textArea.getUI();
		coloredUi = new ColoredConsoleTextAreaUI(colorRegistry);
		documentListener = createDocumentListener();
		document.addDocumentListener(documentListener);
		textArea.addPropertyChangeListener("document", textAreaListener);
		textArea.addPropertyChangeListener("UI", textAreaListener);
		textArea.setUI(coloredUi);
		textArea.repaint();
	}

	private void restoreCurrent()
	{
		if (textArea != null)
		{
			textArea.removePropertyChangeListener("document", textAreaListener);
			textArea.removePropertyChangeListener("UI", textAreaListener);
		}
		if (document != null && documentListener != null)
		{
			document.removeDocumentListener(documentListener);
		}
		if (textArea != null && textArea.getUI() == coloredUi && originalUi != null)
		{
			textArea.setUI(originalUi);
			textArea.repaint();
		}

		textArea = null;
		document = null;
		documentListener = null;
		originalUi = null;
		coloredUi = null;
		colorRegistry.reset();
	}

	private DocumentListener createDocumentListener()
	{
		return new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent event)
			{
				try
				{
					String inserted = event.getDocument().getText(
						event.getOffset(),
						event.getLength());
					colorRegistry.insert(event.getOffset(), inserted);
				}
				catch (BadLocationException ignored)
				{
					colorRegistry.reset();
				}
				if (textArea != null)
				{
					textArea.repaint();
				}
			}

			@Override
			public void removeUpdate(DocumentEvent event)
			{
				if (event.getDocument().getLength() == 0)
				{
					colorRegistry.reset();
				}
				else
				{
					colorRegistry.remove(event.getOffset(), event.getLength());
				}
				if (textArea != null)
				{
					textArea.repaint();
				}
			}

			@Override
			public void changedUpdate(DocumentEvent event)
			{
				// PlainDocument does not emit attribute changes.
			}
		};
	}

	private static Object readField(Object target, String name)
		throws ReflectiveOperationException
	{
		Field field = findField(target.getClass(), name);
		field.setAccessible(true);
		return field.get(target);
	}

	private static Field findField(Class<?> type, String name)
		throws NoSuchFieldException
	{
		for (Class<?> current = type; current != null; current = current.getSuperclass())
		{
			try
			{
				return current.getDeclaredField(name);
			}
			catch (NoSuchFieldException ignored)
			{
				// Continue through the hierarchy for test adapters and future subclasses.
			}
		}
		throw new NoSuchFieldException(name);
	}
}
