package net.runelite.client.plugins.microbot.ui;

import java.awt.Component;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import javax.inject.Provider;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.externalplugins.ExternalPluginManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManifest;
import net.runelite.client.plugins.microbot.ui.search.MicrobotPluginSearch;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Internal settings stay in this panel; external script lifecycle belongs to the title-bar selector. */
public class MicrobotPluginListPanelTest
{
    private static final String HTML_NAME = "<html>[<font color=green>D</font>] Html Fixture";
    private final Map<String, String> config = new HashMap<>();
    private final List<String> failureDialogs = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final List<MicrobotPluginConfigurationDescriptor> openedSettings = new ArrayList<>();
    private final MicrobotBugReporter bugReporter = mock(MicrobotBugReporter.class);
    private ConfigManager configManager;
    private PluginManager pluginManager;
    private MicrobotPluginManager microbotPluginManager;
    private ExternalPluginManager externalPluginManager;
    private LocalPluginsPanel localPluginsPanel;
    private MicrobotPluginListPanel panel;
    private boolean chooseReport;
    private boolean allowUpdate = true;

    @Before
    public void setUp() throws Exception
    {
        configManager = mock(ConfigManager.class);
        pluginManager = mock(PluginManager.class);
        microbotPluginManager = mock(MicrobotPluginManager.class);
        externalPluginManager = mock(ExternalPluginManager.class);
        localPluginsPanel = mock(LocalPluginsPanel.class);
        when(configManager.getConfiguration(anyString(), anyString()))
            .thenAnswer(call -> config.get(call.<String>getArgument(1)));
        doAnswer(call -> config.put(call.getArgument(1), call.getArgument(2)))
            .when(configManager).setConfiguration(anyString(), anyString(), anyString());
        Provider<LocalPluginsPanel> localPanels = () -> localPluginsPanel;
        onEdt(() -> panel = new MicrobotPluginListPanel(configManager, pluginManager, microbotPluginManager,
            externalPluginManager, mock(EventBus.class), mock(Provider.class), localPanels, bugReporter)
        {
            @Override
            boolean askToReport(String name, String reason, boolean alwaysOn)
            {
                failureDialogs.add(reason);
                return chooseReport;
            }

            @Override
            void showError(String title, String message)
            {
                errors.add(message);
            }

            @Override
            boolean confirmInstall(MicrobotPluginManifest manifest, String version)
            {
                return allowUpdate;
            }

            @Override
            void openConfigurationPanel(MicrobotPluginConfigurationDescriptor descriptor)
            {
                openedSettings.add(descriptor);
            }
        });
    }

    @Test
    public void rebuildKeepsInternalPluginsAndTheMicrobotSettingsEntry() throws Exception
    {
        panel.addFakePlugin(new MicrobotPluginConfigurationDescriptor("Microbot", "Settings", new String[0], null, null));
        rebuild(new HtmlPlugin(), new ExternalPlugin(), new HiddenPlugin(), new AlwaysPlugin());

        assertEquals(Arrays.asList(HTML_NAME, "Always Fixture", "Microbot"), names(rows()));
        assertFalse(((Component) field(row("Microbot"), "onOffToggle")).isVisible());
        verify(pluginManager, never()).startPlugin(any());
        verify(pluginManager, never()).stopPlugin(any());
    }

    @Test
    public void savedNamePinsAreReadAndUnpinningSurvivesRebuild() throws Exception
    {
        config.put("pinnedPlugins", HTML_NAME);
        rebuild(new HtmlPlugin());
        assertTrue(row(HTML_NAME).isPinned());

        onEdt(() -> {
            row(HTML_NAME).setPinned(false);
            panel.savePinnedPlugins();
        });
        rebuild(new HtmlPlugin());
        assertFalse(row(HTML_NAME).isPinned());
        assertEquals("", config.get("pinnedPlugins"));
    }

    @Test
    public void pinningAPluginSavesItsDisplayName() throws Exception
    {
        rebuild(new HtmlPlugin(), new LatePlugin());
        onEdt(() -> ((JToggleButton) field(row("Late Fixture"), "pinButton")).doClick(0));

        assertEquals("Late Fixture", config.get("pinnedPlugins"));
        rebuild(new HtmlPlugin(), new LatePlugin());
        assertTrue(row("Late Fixture").isPinned());
    }

    @Test
    public void rowConstructionDoesNotStartOrStopAPlugin() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        rebuild(plugin, new DisabledPlugin(), new AlwaysPlugin());
        onEdt(panel::rebuildPluginList);
        verify(pluginManager, never()).setPluginEnabled(any(), anyBoolean());
        verify(pluginManager, never()).startPlugin(any());
        verify(pluginManager, never()).stopPlugin(any());
    }

    @Test
    public void switchReflectsTheConfiguredEnabledStateAfterPluginEvents() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        when(pluginManager.isPluginEnabled(plugin)).thenReturn(false);
        rebuild(plugin);
        assertFalse(row(HTML_NAME).isOn());

        when(pluginManager.isPluginEnabled(plugin)).thenReturn(true);
        onEdt(() -> panel.onPluginChanged(new PluginChanged(plugin, true)));
        onEdt(() -> { });
        assertTrue(row(HTML_NAME).isOn());
    }

    @Test
    public void rowToggleStartsAndStopsThePluginThroughPluginManager() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        rebuild(plugin);
        onEdt(() -> row(HTML_NAME).toggle());
        verify(pluginManager).setPluginEnabled(plugin, true);
        verify(pluginManager).startPlugin(plugin);

        onEdt(() -> row(HTML_NAME).toggle());
        verify(pluginManager).setPluginEnabled(plugin, false);
        verify(pluginManager).stopPlugin(plugin);
    }

    @Test
    public void alwaysOnAndAuthorDisabledRowsCannotBeToggled() throws Exception
    {
        AlwaysPlugin always = new AlwaysPlugin();
        DisabledPlugin disabled = new DisabledPlugin();
        rebuild(always, disabled);
        assertTrue(row("Always Fixture").isAlwaysOn());
        assertTrue(row("Always Fixture").isNoSwitch());
        assertTrue(row("Disabled Fixture").isNoSwitch());
        assertFalse(((AbstractButton) field(row("Disabled Fixture"), "onOffToggle")).isEnabled());
        onEdt(() -> {
            row("Always Fixture").toggle();
            row("Disabled Fixture").toggle();
        });
        verify(pluginManager, never()).startPlugin(any());
        verify(pluginManager, never()).stopPlugin(any());
    }

    @Test
    public void rowSearchUsesPlainNamesDescriptionsAndTags() throws Exception
    {
        rebuild(new HtmlPlugin(), new BracketPlugin(), new LatePlugin());
        assertTrue(MicrobotPluginSearch.search(rows(), "font").isEmpty());
        assertTrue(MicrobotPluginSearch.search(rows(), "color").isEmpty());
        assertEquals(Collections.singletonList(HTML_NAME), names(MicrobotPluginSearch.search(rows(), "laps")));
        assertEquals(Collections.singletonList("Bracket Fixture"), names(MicrobotPluginSearch.search(rows(), "beta")));
        assertEquals(Collections.singletonList(HTML_NAME), names(MicrobotPluginSearch.search(rows(), "agility")));
    }

    @Test
    public void openWithFilterAndRefreshKeepTheCurrentSearch() throws Exception
    {
        rebuild(new HtmlPlugin(), new LatePlugin());
        onEdt(() -> panel.openWithFilter("late"));
        assertEquals(Collections.singletonList("Late Fixture"), shownNames());
        onEdt(panel::refresh);
        assertEquals(Collections.singletonList("Late Fixture"), shownNames());
        onEdt(() -> panel.openWithFilter("no matching plugin"));
        assertTrue(shownNames().isEmpty());
    }

    @Test
    public void openingConfigurationDoesNotStartThePlugin() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        rebuild(plugin);
        onEdt(() -> row(HTML_NAME).openGroupConfigPanel());
        assertEquals(Collections.singletonList(row(HTML_NAME).getPluginConfig()), openedSettings);
        verify(pluginManager, never()).startPlugin(any());
    }

    @Test
    public void hubUninstallUsesTheArtifactNameOnTheDescriptor() throws Exception
    {
        MicrobotPluginConfigurationDescriptor descriptor = hubDescriptor(new HtmlPlugin(), "HubArtifact");
        when(microbotPluginManager.removePlugin(any())).thenReturn(
            CompletableFuture.completedFuture(LivePluginManager.OperationResult.success("Removed")));
        onEdt(() -> panel.uninstall(descriptor));
        onEdt(() -> { });
        verify(microbotPluginManager).removePlugin(argThat(manifest -> "HubArtifact".equals(manifest.getInternalName())));
        verify(externalPluginManager, never()).remove(anyString());
    }

    @Test
    public void uninstallWithoutAnArtifactDoesNothing() throws Exception
    {
        rebuild(new HtmlPlugin());
        onEdt(() -> panel.uninstall(row(HTML_NAME).getPluginConfig()));
        verify(microbotPluginManager, never()).removePlugin(any());
    }

    @Test
    public void failedHubUninstallShowsTheFailure() throws Exception
    {
        when(microbotPluginManager.removePlugin(any())).thenReturn(
            CompletableFuture.completedFuture(LivePluginManager.OperationResult.failure("Still running")));
        onEdt(() -> panel.uninstall(hubDescriptor(new HtmlPlugin(), "HubArtifact")));
        onEdt(() -> { });
        assertEquals(Collections.singletonList("Still running"), errors);
    }

    @Test
    public void hubDescriptorSuppliesItsSearchKeywords() throws Exception
    {
        MicrobotPluginListItem item = new MicrobotPluginListItem(panel, hubDescriptor(new HtmlPlugin(), "HubArtifact"));
        assertEquals("HubArtifact", item.getPluginConfig().getInternalPluginHubName());
        assertTrue(item.getKeywords().contains("HubArtifact"));
        assertTrue(item.getKeywords().contains("pluginhub"));
    }

    @Test
    public void aFailedStatusCanBeReportedOrCleared() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        rebuild(plugin);
        MicrobotPluginFailures.failed(plugin, new IllegalStateException("Missing config"));
        row(HTML_NAME).setStatus(MicrobotPluginRowStatus.of("Missing config", null, null, null, null, false));
        onEdt(() -> panel.onStatusClicked(row(HTML_NAME)));
        assertEquals(Collections.singletonList("IllegalStateException: Missing config"), failureDialogs);
        verify(bugReporter, never()).open(any(), any());
        assertNull(MicrobotPluginFailures.failure(plugin));

        MicrobotPluginFailures.failed(plugin, new IllegalStateException("Missing config"));
        chooseReport = true;
        onEdt(() -> panel.onStatusClicked(row(HTML_NAME)));
        verify(bugReporter).open(panel, plugin);
        MicrobotPluginFailures.clear(plugin);
    }

    @Test
    public void blockedHubStatusOpensTheHubWithoutStartingAPlugin() throws Exception
    {
        List<String> searches = new ArrayList<>();
        panel.setOpenHub(searches::add);
        MicrobotPluginListItem item = new MicrobotPluginListItem(panel, hubDescriptor(new HtmlPlugin(), "HubArtifact"));
        item.setStatus(MicrobotPluginRowStatus.of(null, "disabled", null, null, null, false));
        onEdt(() -> panel.onStatusClicked(item));
        assertEquals(Collections.singletonList("Html Fixture"), searches);
        verify(pluginManager, never()).startPlugin(any());
    }

    @Test
    public void blockedLocalStatusUsesTheInjectedLocalPluginsPanel() throws Exception
    {
        MicrobotPluginListItem item = new MicrobotPluginListItem(panel,
            new MicrobotPluginConfigurationDescriptor("Local JAR", "", new String[0], null, null));
        item.setStatus(MicrobotPluginRowStatus.of(null, "Invalid JAR", null, null, null, false));
        onEdt(() -> panel.onStatusClicked(item));
        verify(localPluginsPanel).open(panel);
    }

    @Test
    public void updateUsesTheHubPreInstallCheckAndSerializedManager() throws Exception
    {
        HtmlPlugin plugin = new HtmlPlugin();
        rebuild(plugin);
        MicrobotPluginManifest manifest = new MicrobotPluginManifest();
        manifest.setInternalName("HubArtifact");
        MicrobotPluginManager.OutdatedPluginUpdate update =
            outdatedUpdate("HubArtifact", "Fixture", "1.0", "2.0");
        when(microbotPluginManager.findUpdate(plugin)).thenReturn(Optional.of(update));
        when(microbotPluginManager.getManifestMap()).thenReturn(Collections.singletonMap("HubArtifact", manifest));
        when(microbotPluginManager.updatePlugin(manifest, "2.0")).thenReturn(
            CompletableFuture.completedFuture(LivePluginManager.OperationResult.success("Updated")));
        row(HTML_NAME).setStatus(MicrobotPluginRowStatus.of(null, null, null, "1.0", "2.0", false));
        allowUpdate = false;
        onEdt(() -> panel.onStatusClicked(row(HTML_NAME)));
        verify(microbotPluginManager, never()).updatePlugin(any(), any());

        allowUpdate = true;
        onEdt(() -> panel.onStatusClicked(row(HTML_NAME)));
        onEdt(() -> { });
        verify(microbotPluginManager).updatePlugin(manifest, "2.0");
    }

    @Test
    public void jarRefreshDisablesControlsAndRestoresTheirPreviousState() throws Exception
    {
        rebuild(new HtmlPlugin(), new DisabledPlugin());
        CompletableFuture<MicrobotPluginManager.SideLoadRefreshResult> refresh = new CompletableFuture<>();
        when(microbotPluginManager.refreshSideLoadedPlugins()).thenReturn(refresh);
        JButton reload = (JButton) field(panel, "refreshScriptsButton");
        AbstractButton disabled = (AbstractButton) field(row("Disabled Fixture"), "onOffToggle");
        AbstractButton enabled = (AbstractButton) field(row(HTML_NAME), "onOffToggle");

        onEdt(() -> reload.doClick(0));
        assertFalse(reload.isEnabled());
        assertFalse(enabled.isEnabled());
        assertFalse(disabled.isEnabled());
        verify(microbotPluginManager).refreshSideLoadedPlugins();

        refresh.complete(new MicrobotPluginManager.SideLoadRefreshResult());
        onEdt(() -> { });
        assertTrue(reload.isEnabled());
        assertTrue(enabled.isEnabled());
        assertFalse(disabled.isEnabled());
        assertFalse(reload.getToolTipText().contains("Reloading"));
    }

    @Test
    public void failureMessageExplainsTheNextActionBeforeTheError()
    {
        assertTrue(MicrobotPluginListPanel.failureMessage("Fixture", "Missing config", false)
            .contains("switched off. Switch it on to try again"));
        assertTrue(MicrobotPluginListPanel.failureMessage("Fixture", "Missing config", true)
            .contains("Restart the client to try again"));
        assertTrue(MicrobotPluginListPanel.failureMessage("Fixture", "Missing config", false)
            .endsWith("Error: Missing config"));
    }

    @Test
    public void blockedPluginsNoticeEscapesNamesAndReasons()
    {
        String message = MicrobotPluginListPanel.blockedPluginsMessage(
            Collections.singletonMap("artifact", "<bad>&reason"), name -> "<script>");
        assertTrue(message.contains("&lt;script&gt;"));
        assertTrue(message.contains("&lt;bad&gt;&amp;reason"));
        assertFalse(message.contains("<script>"));
    }

    @Test
    public void sortMenuHelperKeepsOptionsAndExtraActionAccessible() throws Exception
    {
        JPopupMenu menu = new JPopupMenu();
        Map<String, JMenuItem> items = new LinkedHashMap<>();
        List<String> selected = new ArrayList<>();
        JMenuItem extra = new JMenuItem("Local Plugins");
        JButton button = MicrobotPluginListPanel.createSortButton("Sort plugins", menu, items,
            new String[]{"Name", "Author"}, value -> value, "Name", selected::add, extra);
        assertEquals("Sort plugins", button.getAccessibleContext().getAccessibleName());
        assertEquals(4, menu.getComponentCount());
        assertSame(extra, menu.getComponent(3));
        onEdt(() -> items.get("Author").doClick(0));
        assertEquals(Collections.singletonList("Author"), selected);
    }

    private static MicrobotPluginManager.OutdatedPluginUpdate outdatedUpdate(
        String artifact, String name, String installed, String latest) throws Exception
    {
        java.lang.reflect.Constructor<MicrobotPluginManager.OutdatedPluginUpdate> constructor =
            MicrobotPluginManager.OutdatedPluginUpdate.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(artifact, name, installed, latest);
    }

    private static MicrobotPluginConfigurationDescriptor hubDescriptor(Plugin plugin, String artifact)
    {
        return new MicrobotPluginConfigurationDescriptor(HTML_NAME, "Runs laps", new String[0], plugin,
            null, null, Collections.emptyList(), artifact);
    }

    private void rebuild(Plugin... plugins) throws Exception
    {
        when(pluginManager.getPlugins()).thenReturn(Arrays.asList(plugins));
        onEdt(panel::rebuildPluginList);
        onEdt(() -> { });
    }

    @SuppressWarnings("unchecked")
    private List<MicrobotPluginListItem> rows()
    {
        return (List<MicrobotPluginListItem>) field(panel, "pluginList");
    }

    private MicrobotPluginListItem row(String name)
    {
        return rows().stream().filter(item -> item.getPluginConfig().getName().equals(name)).findFirst().get();
    }

    private static List<String> names(List<MicrobotPluginListItem> rows)
    {
        return rows.stream().map(item -> item.getPluginConfig().getName()).collect(Collectors.toList());
    }

    private List<String> shownNames()
    {
        JPanel main = (JPanel) field(panel, "mainPanel");
        return Arrays.stream(main.getComponents()).filter(MicrobotPluginListItem.class::isInstance)
            .map(MicrobotPluginListItem.class::cast).map(item -> item.getPluginConfig().getName()).collect(Collectors.toList());
    }

    private static Object field(Object owner, String name)
    {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass())
        {
            try
            {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(owner);
            }
            catch (NoSuchFieldException ignored)
            {
                // An anonymous fixture may inherit the field.
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("Missing field " + name);
    }

    private static void onEdt(Runnable task) throws Exception
    {
        SwingUtilities.invokeAndWait(task);
    }

    @PluginDescriptor(name = HTML_NAME, description = "Runs laps", tags = {"agility"})
    public static class HtmlPlugin extends Plugin { }

    @PluginDescriptor(name = "Late Fixture")
    public static class LatePlugin extends Plugin { }

    @PluginDescriptor(name = "Bracket Fixture", description = "[BETA] Fights giants")
    public static class BracketPlugin extends Plugin { }

    @PluginDescriptor(name = "Always Fixture", alwaysOn = true)
    public static class AlwaysPlugin extends Plugin { }

    @PluginDescriptor(name = "Disabled Fixture", disable = true)
    public static class DisabledPlugin extends Plugin { }

    @PluginDescriptor(name = "External Fixture", isExternal = true)
    public static class ExternalPlugin extends Plugin { }

    @PluginDescriptor(name = "Hidden Fixture", hidden = true)
    public static class HiddenPlugin extends Plugin { }
}
