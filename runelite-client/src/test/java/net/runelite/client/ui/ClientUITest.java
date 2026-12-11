package net.runelite.client.ui;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.joran.spi.ConsoleTarget;
import java.awt.Component;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.inject.Provider;
import javax.swing.JDialog;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.Document;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.input.MouseManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

public class ClientUITest
{
	private ConfigManager configManager;
	private EventBus eventBus;
	private ClientUI clientUI;
	private RuneLiteConfig config;
	private Component previousClient;
	private ContainableFrame previousFrame;
	private PrintStream originalOut;
	private ConsoleAppender<ILoggingEvent> stdoutAppender;

	@Before
	public void setUp() throws Exception
	{
		originalOut = System.out;
		configManager = mock(ConfigManager.class);
		eventBus = new EventBus();
		config = mock(RuneLiteConfig.class);
		previousClient = ClientUI.getClient();
		previousFrame = ClientUI.getFrame();
		clientUI = createClientUI("", null, null);
		eventBus.register(clientUI);
	}

	private ClientUI createClientUI(String windowTitleOverride, Client client, ClientThread clientThread) throws Exception
	{
		Constructor<ClientUI> constructor = ClientUI.class.getDeclaredConstructor(RuneLiteConfig.class, MouseManager.class,
			Client.class, ConfigManager.class, Provider.class, EventBus.class, boolean.class, String.class, String.class,
			Provider.class, Provider.class);
		constructor.setAccessible(true);
		return constructor.newInstance(config, null, client, configManager,
			(Provider<ClientThread>) () -> clientThread, eventBus, false, "Microbot", windowTitleOverride, null, null);
	}

	@After
	public void tearDown() throws Exception
	{
		System.setOut(originalOut);
		set("client", previousClient);
		set("frame", previousFrame);
		LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
		Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
		ConsoleLogAppender consoleLogAppender = (ConsoleLogAppender) get("consoleLogAppender");
		if (consoleLogAppender != null)
		{
			consoleLogAppender.uninstall();
		}
		if (stdoutAppender != null)
		{
			root.detachAppender(stdoutAppender);
			stdoutAppender.stop();
			ConsoleLogAppender.bindStdoutAppenders(context, ConsoleTarget.SystemOut.getStream());
		}
	}

	@Test
	public void consoleInitializationKeepsStdoutLogLinesOutOfThePanel() throws Exception
	{
		ByteArrayOutputStream terminal = new ByteArrayOutputStream();
		System.setOut(new PrintStream(terminal, true, StandardCharsets.UTF_8));

		LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
		PatternLayoutEncoder encoder = new PatternLayoutEncoder();
		encoder.setContext(context);
		encoder.setPattern("%msg%n");
		encoder.start();
		stdoutAppender = new ConsoleAppender<>();
		stdoutAppender.setContext(context);
		stdoutAppender.setEncoder(encoder);
		stdoutAppender.start();
		Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
		root.addAppender(stdoutAppender);

		AtomicReference<LogConsolePanel> panel = new AtomicReference<>();
		onEdt(() -> panel.set(new LogConsolePanel()));
		set("consolePanel", panel.get());
		Method initialize = ClientUI.class.getDeclaredMethod("initializeConsoleLogging");
		initialize.setAccessible(true);
		initialize.invoke(clientUI);

		String line = "console init probe " + System.nanoTime();
		root.warn(line);
		onEdt(() -> { });
		onEdt(() -> { });

		JTextPane textArea = (JTextPane) ((JScrollPane) panel.get().getComponent(1)).getViewport().getView();
		AtomicReference<String> text = new AtomicReference<>();
		onEdt(() ->
		{
			Document document = textArea.getDocument();
			text.set(document.getText(0, document.getLength()));
		});

		assertEquals(1, occurrences(text.get(), line));
		assertTrue(terminal.toString(StandardCharsets.UTF_8).contains(line));
	}

	@Test
	public void customTitleWaitsForEngineStartAndSurvivesTitleUpdates() throws Exception
	{
		Client gameClient = (Client) mock(Component.class, withSettings().extraInterfaces(Client.class));
		ClientThread clientThread = mock(ClientThread.class);
		eventBus.unregister(clientUI);
		clientUI = createClientUI("Account 12", gameClient, clientThread);
		eventBus.register(clientUI);
		ContainableFrame frame = mock(ContainableFrame.class, RETURNS_DEEP_STUBS);
		set("frame", frame);
		AtomicBoolean titleSetOnEdt = new AtomicBoolean();
		doAnswer(invocation ->
		{
			titleSetOnEdt.set(SwingUtilities.isEventDispatchThread());
			return null;
		}).when(frame).setTitle(anyString());

		invoke("scheduleWindowTitleAfterEngineStart");
		ArgumentCaptor<BooleanSupplier> poll = ArgumentCaptor.forClass(BooleanSupplier.class);
		verify(clientThread).invokeLater(poll.capture());
		when(gameClient.getGameState()).thenReturn(GameState.UNKNOWN);
		assertFalse(poll.getValue().getAsBoolean());
		when(gameClient.getGameState()).thenReturn(GameState.STARTING);
		assertFalse(poll.getValue().getAsBoolean());
		verify(frame, never()).setTitle(anyString());

		when(gameClient.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		assertTrue(poll.getValue().getAsBoolean());
		onEdt(() -> { });
		verify(frame).setTitle("Account 12");
		assertTrue(titleSetOnEdt.get());

		clearInvocations(frame, clientThread);
		when(config.usernameInTitle()).thenReturn(true);
		GameStateChanged loggedIn = new GameStateChanged();
		loggedIn.setGameState(GameState.LOGGED_IN);
		eventBus.post(loggedIn);
		verify(clientThread, never()).invokeLater(org.mockito.ArgumentMatchers.any(BooleanSupplier.class));
		when(config.gameSize()).thenReturn(Constants.GAME_FIXED_SIZE);
		set("lastClientSize", Constants.GAME_FIXED_SIZE);
		onEdt(() -> invoke("updateFrameConfig", boolean.class, false));
		verify(frame).setTitle("Account 12");
	}

	@Test
	public void consoleUsesItsOwnDialogWithoutChangingTheGamePanel() throws Exception
	{
		AtomicReference<LogConsolePanel> panel = new AtomicReference<>();
		onEdt(() -> panel.set(new LogConsolePanel()));
		set("consolePanel", panel.get());
		JDialog dialog = mock(JDialog.class);
		set("consoleDialog", dialog);

		onEdt(() -> invoke("setConsoleVisible", boolean.class, true));
		verify(dialog).setVisible(true);
		verify(dialog).toFront();
		assertTrue((Boolean) get("consoleVisible"));
		onEdt(() -> invoke("setConsoleVisible", boolean.class, false));
		verify(dialog).setVisible(false);
		assertFalse((Boolean) get("consoleVisible"));
	}

	private void invoke(String name) throws Exception
	{
		Method method = ClientUI.class.getDeclaredMethod(name);
		method.setAccessible(true);
		method.invoke(clientUI);
	}

	private void invoke(String name, Class<?> argumentType, Object argument) throws Exception
	{
		Method method = ClientUI.class.getDeclaredMethod(name, argumentType);
		method.setAccessible(true);
		method.invoke(clientUI, argument);
	}

	private Object get(String name) throws ReflectiveOperationException
	{
		Field field = ClientUI.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(clientUI);
	}

	private void set(String name, Object value) throws ReflectiveOperationException
	{
		Field field = ClientUI.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(clientUI, value);
	}

	private static int occurrences(String text, String needle)
	{
		int count = 0;
		for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1))
		{
			count++;
		}
		return count;
	}

	private static void onEdt(ThrowingRunnable runnable) throws Exception
	{
		AtomicReference<Exception> failure = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() ->
		{
			try
			{
				runnable.run();
			}
			catch (Exception ex)
			{
				failure.set(ex);
			}
		});
		if (failure.get() != null)
		{
			throw failure.get();
		}
	}

	private interface ThrowingRunnable
	{
		void run() throws Exception;
	}
}
