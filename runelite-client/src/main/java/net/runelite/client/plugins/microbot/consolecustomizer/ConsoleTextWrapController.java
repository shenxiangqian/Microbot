/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import java.awt.Component;
import java.awt.Container;
import java.beans.PropertyChangeListener;
import java.lang.reflect.Field;
import java.util.Objects;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.ClientUI;

@Slf4j
@Singleton
final class ConsoleTextWrapController
{
	private static final String CONSOLE_PANEL_FIELD = "consolePanel";

	private final Object clientUi;
	private final ConsoleUiWatcher uiWatcher = new ConsoleUiWatcher();
	private final PropertyChangeListener settingsListener = event -> applyWrapping();
	private JTextArea textArea;
	private JScrollPane scrollPane;
	private boolean originalLineWrap;
	private boolean originalWrapStyleWord;
	private int originalHorizontalPolicy;
	private boolean reflectionWarningLogged;
	private boolean running;
	private boolean applying;

	@Inject
	ConsoleTextWrapController(ClientUI clientUi)
	{
		this((Object) clientUi);
	}

	ConsoleTextWrapController(Object clientUi)
	{
		this.clientUi = Objects.requireNonNull(clientUi);
	}

	void start()
	{
		if (!running)
		{
			running = true;
			uiWatcher.start(this::findConsolePanel, this::refresh);
		}
	}

	void stop()
	{
		running = false;
		uiWatcher.stop();
		restoreCurrent();
	}

	void refresh()
	{
		if (!running || applying)
		{
			return;
		}
		try
		{
			Object consolePanel = readField(clientUi, CONSOLE_PANEL_FIELD);
			if (!(consolePanel instanceof Component))
			{
				restoreCurrent();
				return;
			}

			JTextArea foundTextArea = findTextArea((Component) consolePanel);
			JScrollPane foundScrollPane = foundTextArea == null
				? null
				: (JScrollPane) SwingUtilities.getAncestorOfClass(
					JScrollPane.class,
					foundTextArea);
			if (foundTextArea == null || foundScrollPane == null)
			{
				restoreCurrent();
				return;
			}

			if (foundTextArea != textArea || foundScrollPane != scrollPane)
			{
				restoreCurrent();
				textArea = foundTextArea;
				scrollPane = foundScrollPane;
				originalLineWrap = textArea.getLineWrap();
				originalWrapStyleWord = textArea.getWrapStyleWord();
				originalHorizontalPolicy = scrollPane.getHorizontalScrollBarPolicy();
				textArea.addPropertyChangeListener("lineWrap", settingsListener);
				textArea.addPropertyChangeListener("wrapStyleWord", settingsListener);
				scrollPane.addPropertyChangeListener("horizontalScrollBarPolicy", settingsListener);
			}

			applyWrapping();
		}
		catch (ReflectiveOperationException | RuntimeException ex)
		{
			if (!reflectionWarningLogged)
			{
				reflectionWarningLogged = true;
				log.warn("Unable to enable wrapping in the embedded console", ex);
			}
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

	private void applyWrapping()
	{
		if (!running || applying || textArea == null || scrollPane == null)
		{
			return;
		}
		applying = true;
		try
		{
			if (!textArea.getLineWrap())
			{
				textArea.setLineWrap(true);
			}
			if (!textArea.getWrapStyleWord())
			{
				textArea.setWrapStyleWord(true);
			}
			if (scrollPane.getHorizontalScrollBarPolicy() != JScrollPane.HORIZONTAL_SCROLLBAR_NEVER)
			{
				scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
			}
		}
		finally
		{
			applying = false;
		}
	}

	private void restoreCurrent()
	{
		if (textArea != null)
		{
			textArea.removePropertyChangeListener("lineWrap", settingsListener);
			textArea.removePropertyChangeListener("wrapStyleWord", settingsListener);
			textArea.setLineWrap(originalLineWrap);
			textArea.setWrapStyleWord(originalWrapStyleWord);
			textArea.revalidate();
		}
		if (scrollPane != null)
		{
			scrollPane.removePropertyChangeListener("horizontalScrollBarPolicy", settingsListener);
			scrollPane.setHorizontalScrollBarPolicy(originalHorizontalPolicy);
			scrollPane.revalidate();
		}
		textArea = null;
		scrollPane = null;
	}

	static JTextArea findTextArea(Component root)
	{
		if (root instanceof JTextArea)
		{
			return (JTextArea) root;
		}
		if (root instanceof Container)
		{
			for (Component child : ((Container) root).getComponents())
			{
				JTextArea found = findTextArea(child);
				if (found != null)
				{
					return found;
				}
			}
		}
		return null;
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
