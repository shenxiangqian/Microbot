package net.runelite.client.plugins.microbot;

import java.awt.Canvas;
import java.awt.Component;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.client.input.KeyManager;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ClientUI;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The manual input choice survives script starts, stops and pauses independently of script lifecycle. */
public class InputSelectorScriptsTest
{
    private Component game;
    private Canvas canvas;
    private Object previousGame;
    private Object previousClient;
    private InputSelector selector;
    private Fixture script;

    @Before
    public void before() throws Exception
    {
        ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
        game = new Canvas();
        canvas = new Canvas();
        previousGame = swap(ClientUI.class, "client", game);
        Client client = mock(Client.class);
        when(client.getCanvas()).thenReturn(canvas);
        previousClient = swap(Microbot.class, "client", client);
        selector = new InputSelector(mock(ClientToolbar.class), mock(MouseManager.class), mock(KeyManager.class));
        onEdt(selector::startUp);
        script = new Fixture();
    }

    @After
    public void after() throws Exception
    {
        try
        {
            ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
            if (script != null)
            {
                script.shutdown();
                script.disposeForUnload();
            }
            if (selector != null)
            {
                onEdt(selector::shutDown);
            }
        }
        finally
        {
            swap(ClientUI.class, "client", previousGame);
            swap(Microbot.class, "client", previousClient);
        }
    }

    @Test
    public void startingAndStoppingAScriptKeepsInputEnabled() throws Exception
    {
        script.startAndAwait();
        assertInputEnabled(true);

        script.shutdown();
        assertInputEnabled(true);
    }

    @Test
    public void inputTheUserTurnedOffStaysOffAcrossScriptRestarts() throws Exception
    {
        onEdt(selector::disableClick);
        script.startAndAwait();
        assertInputEnabled(false);

        script.shutdown();
        assertInputEnabled(false);

        script.startAndAwait();
        assertInputEnabled(false);
        script.shutdown();
        assertInputEnabled(false);
    }

    @Test
    public void theUsersLastChoiceDuringARunStandsAfterTheScriptStops() throws Exception
    {
        script.startAndAwait();
        onEdt(selector::disableClick);
        assertInputEnabled(false);

        onEdt(selector::enableClick);
        script.shutdown();
        assertInputEnabled(true);
    }

    @Test
    public void pausingAndResumingDoesNotOverrideTheManualInputChoice() throws Exception
    {
        onEdt(selector::disableClick);
        script.startAndAwait();
        ScriptPauseController.setPaused(true).get(5, TimeUnit.SECONDS);
        assertInputEnabled(false);

        ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
        assertInputEnabled(false);
    }

    @Test
    public void aChoiceMadeWhilePausedSurvivesResumeAndScriptShutdown() throws Exception
    {
        onEdt(selector::disableClick);
        ScriptPauseController.setPaused(true).get(5, TimeUnit.SECONDS);
        script.startAndAwait();
        onEdt(selector::enableClick);
        assertInputEnabled(true);

        ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
        script.shutdown();
        assertInputEnabled(true);
    }

    @Test
    public void inputCanBeDisabledWhilePausedAndStaysDisabledAfterResume() throws Exception
    {
        ScriptPauseController.setPaused(true).get(5, TimeUnit.SECONDS);
        onEdt(selector::disableClick);
        assertInputEnabled(false);

        ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
        assertInputEnabled(false);
    }

    @Test
    public void stoppingAScriptWhilePausedDoesNotChangeTheManualChoice() throws Exception
    {
        script.startAndAwait();
        onEdt(selector::disableClick);
        ScriptPauseController.setPaused(true).get(5, TimeUnit.SECONDS);
        script.shutdown();
        assertInputEnabled(false);

        ScriptPauseController.setPaused(false).get(5, TimeUnit.SECONDS);
        assertInputEnabled(false);
    }

    @Test
    public void selectorShutdownRestoresInputWithoutResumingScripts() throws Exception
    {
        onEdt(selector::disableClick);
        ScriptPauseController.setPaused(true).get(5, TimeUnit.SECONDS);
        onEdt(selector::shutDown);

        assertInputEnabled(true);
        assertTrue(ScriptPauseController.isPaused());
    }

    private void assertInputEnabled(boolean expected)
    {
        if (expected)
        {
            assertTrue(game.isEnabled());
            assertTrue(canvas.isFocusable());
        }
        else
        {
            assertFalse(game.isEnabled());
            assertFalse(canvas.isFocusable());
        }
    }

    private static void onEdt(Runnable task) throws Exception
    {
        SwingUtilities.invokeAndWait(task);
    }

    private static Object swap(Class<?> type, String name, Object value) throws Exception
    {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        Object old = field.get(null);
        field.set(null, value);
        return old;
    }

    private static final class Fixture extends Script
    {
        void startAndAwait() throws InterruptedException
        {
            CountDownLatch started = new CountDownLatch(1);
            mainScheduledFuture = scheduledExecutorService.scheduleWithFixedDelay(started::countDown,
                0, 1, TimeUnit.SECONDS);
            assertTrue("the script loop must start before observing its input state", started.await(5, TimeUnit.SECONDS));
            assertTrue(isRunning());
        }
    }
}
