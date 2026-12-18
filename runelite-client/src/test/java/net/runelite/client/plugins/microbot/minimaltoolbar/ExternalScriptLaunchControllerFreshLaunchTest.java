/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Field;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigDescriptor;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.PluginEntry;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ClientUI;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExternalScriptLaunchControllerFreshLaunchTest
{
	private static final String ARTIFACT_ID = "fresh-script";
	private static final String SOURCE = "fresh-script.jar";

	private final PluginManager plugins = mock(PluginManager.class);
	private final MicrobotPluginManager microbotPlugins = mock(MicrobotPluginManager.class);
	private final DeferredExternalPluginCoordinator livePlugins = mock(DeferredExternalPluginCoordinator.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private final ScriptControlToolbar toolbar = mock(ScriptControlToolbar.class);
	private final ClientToolbar clientToolbar = mock(ClientToolbar.class);
	private final MicrobotPluginListPanel pluginListPanel = mock(MicrobotPluginListPanel.class);
	private final ExistingMicrobotUiBridge uiBridge = mock(ExistingMicrobotUiBridge.class);
	private final Plugin original = new FreshPlugin();
	private final Plugin replacement = new FreshPlugin();
	private final AtomicReference<List<Plugin>> installedPlugins = new AtomicReference<>();
	private final AtomicReference<List<Plugin>> activePlugins = new AtomicReference<>(Collections.emptyList());
	private final AtomicReference<List<PluginEntry>> installedArtifacts = new AtomicReference<>();
	private final CompletableFuture<OperationResult> rescan = new CompletableFuture<>();
	private final CompletableFuture<OperationResult> reload = new CompletableFuture<>();
	private ExternalScriptLaunchController controller;
	private MockedStatic<JOptionPane> dialogs;

	@Before
	public void setUp() throws Exception
	{
		installedPlugins.set(Collections.singletonList(original));
		installedArtifacts.set(Collections.singletonList(artifact(ARTIFACT_ID, SOURCE)));
		when(plugins.getActivePlugins()).thenAnswer(invocation -> activePlugins.get());
		when(plugins.isPluginActive(any())).thenAnswer(invocation -> activePlugins.get().contains(invocation.getArgument(0)));
		when(microbotPlugins.getInstalledPlugins()).thenAnswer(invocation -> installedPlugins.get());
		when(livePlugins.getInstalledPlugins()).thenAnswer(invocation -> installedArtifacts.get());
		when(livePlugins.rescan()).thenReturn(rescan);
		when(livePlugins.reload(anyString())).thenReturn(reload);
		when(toolbar.getState()).thenReturn(ScriptControlState.IDLE);
		when(plugins.startPlugin(replacement)).thenAnswer(invocation ->
		{
			activePlugins.set(Collections.singletonList(replacement));
			return true;
		});
		controller = new ExternalScriptLaunchController(
			plugins, microbotPlugins, livePlugins, configManager,
			() -> pluginListPanel, clientToolbar, mock(ClientUI.class), toolbar);
		setField(controller, "initialized", true);
		setField(controller, "uiBridge", uiBridge);
		SwingUtilities.invokeAndWait(() -> dialogs = mockStatic(JOptionPane.class));
	}

	@After
	public void tearDown() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			controller.shutDown();
			dialogs.close();
		});
	}

	@Test
	public void unchangedJarIsReloadedBeforeStartingItsNewInstance() throws Exception
	{
		prepare();
		verify(toolbar).setTransitioning(true);
		verify(plugins, never()).startPlugin(any());

		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		verify(livePlugins).reload(ARTIFACT_ID);
		verify(plugins, never()).startPlugin(any());

		completeReload();

		verify(plugins).setPluginEnabled(replacement, true);
		verify(plugins).startPlugin(replacement);
		verify(plugins, never()).startPlugin(original);
		assertIdleTransition();
	}

	@Test
	public void opensConfigurationForNewInstanceAfterReload() throws Exception
	{
		Config config = mock(Config.class);
		ConfigDescriptor descriptor = mock(ConfigDescriptor.class);
		when(plugins.getPluginConfigProxy(replacement)).thenReturn(config);
		when(configManager.getConfigDescriptor(config)).thenReturn(descriptor);
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		completeReload();

		verify(uiBridge).openConfigurationPanel(pluginListPanel, replacement, clientToolbar);
		verify(plugins, never()).getPluginConfigProxy(original);
		verify(plugins, never()).startPlugin(any());
		assertIdleTransition();
	}

	@Test
	public void usesCurrentArtifactIdAfterDirectoryRefresh() throws Exception
	{
		prepare();
		installedArtifacts.set(Collections.singletonList(artifact("updated-artifact", SOURCE)));
		rescan.complete(OperationResult.success("Updated"));
		flushEdt();

		verify(livePlugins).reload("updated-artifact");
		verify(livePlugins, never()).reload(ARTIFACT_ID);
		completeReload();
		verify(plugins).startPlugin(replacement);
	}

	@Test
	public void recognizesRenamedJarByArtifactIdentity() throws Exception
	{
		prepare();
		installedArtifacts.set(Collections.singletonList(artifact(ARTIFACT_ID, "renamed-script.jar")));
		rescan.complete(OperationResult.success("Renamed"));
		flushEdt();

		verify(livePlugins).reload(ARTIFACT_ID);
		completeReload();
		verify(plugins).startPlugin(replacement);
	}

	@Test
	public void recognizesUpdatedArtifactIdAndFilenameByUniqueScriptClass() throws Exception
	{
		prepare();
		installedArtifacts.set(Collections.singletonList(artifact("updated-artifact", "renamed-script.jar")));
		installedPlugins.set(Collections.singletonList(new FreshPlugin()));
		rescan.complete(OperationResult.success("Updated and renamed"));
		flushEdt();

		verify(livePlugins).reload("updated-artifact");
		verify(livePlugins, never()).reload(ARTIFACT_ID);
		completeReload();
		verify(plugins).startPlugin(replacement);
	}

	@Test
	public void ambiguousReplacementInstancesDoNotReloadAnArbitraryScript() throws Exception
	{
		prepare();
		installedArtifacts.set(Collections.singletonList(artifact("updated-artifact", "renamed-script.jar")));
		installedPlugins.set(Arrays.asList(new FreshPlugin(), new FreshPlugin()));
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void ambiguousReplacementArtifactsDoNotReloadAnArbitraryJar() throws Exception
	{
		prepare();
		installedArtifacts.set(Arrays.asList(
			artifact("updated-one", "renamed-one.jar"),
			artifact("updated-two", "renamed-two.jar")));
		installedPlugins.set(Collections.singletonList(new FreshPlugin()));
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void configuredLaunchRemapsLastManagedSiblingToItsNewInstance() throws Exception
	{
		Plugin oldSibling = new SiblingPlugin();
		Plugin newSibling = new SiblingPlugin();
		PluginEntry artifact = artifact(ARTIFACT_ID, SOURCE);
		when(artifact.getClassNames()).thenReturn(Arrays.asList(
			FreshPlugin.class.getName(), SiblingPlugin.class.getName()));
		installedArtifacts.set(Collections.singletonList(artifact));
		installedPlugins.set(Arrays.asList(original, oldSibling));
		setField(controller, "lastPlugin", oldSibling);
		setField(controller, "lastIdentity", ExternalScriptIdentity.of(
			ARTIFACT_ID, SiblingPlugin.class.getName(), Paths.get(SOURCE), "Sibling"));
		Config config = mock(Config.class);
		when(plugins.getPluginConfigProxy(replacement)).thenReturn(config);
		when(configManager.getConfigDescriptor(config)).thenReturn(mock(ConfigDescriptor.class));
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		installedPlugins.set(Arrays.asList(replacement, newSibling));
		reload.complete(OperationResult.success("Reloaded"));
		flushEdt();

		verify(uiBridge).openConfigurationPanel(pluginListPanel, replacement, clientToolbar);
		verify(plugins, never()).startPlugin(any());
		assertSame(newSibling, getField(controller, "lastPlugin"));
		ExternalScriptIdentity lastIdentity = (ExternalScriptIdentity) getField(controller, "lastIdentity");
		assertTrue(lastIdentity.matches(newSibling));
		assertTrue(lastIdentity.matches(artifact));
		assertIdleTransition();
	}

	@Test
	public void duplicateLaunchRequestDoesNotQueueAnotherReload() throws Exception
	{
		prepare();
		prepare();
		verify(livePlugins, times(1)).rescan();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		verify(livePlugins, times(1)).reload(ARTIFACT_ID);
		completeReload();
		verify(plugins, times(1)).startPlugin(replacement);
	}

	@Test
	public void scriptStartingDuringRefreshPreventsReload() throws Exception
	{
		prepare();
		activePlugins.set(Collections.singletonList(original));
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertIdleTransition();
	}

	@Test
	public void runningSiblingInSameJarPreventsReload() throws Exception
	{
		Plugin sibling = new SiblingPlugin();
		PluginEntry artifact = artifact(ARTIFACT_ID, SOURCE);
		when(artifact.getClassNames()).thenReturn(Arrays.asList(
			FreshPlugin.class.getName(), SiblingPlugin.class.getName()));
		installedArtifacts.set(Collections.singletonList(artifact));
		activePlugins.set(Collections.singletonList(sibling));
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertIdleTransition();
	}

	@Test
	public void failedRefreshDoesNotReloadOrStartOldInstance() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.failure("Refresh failed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void synchronousRefreshFailureRestoresControlsWithoutStartingScript() throws Exception
	{
		when(livePlugins.rescan()).thenThrow(new IllegalStateException("Refresh unavailable"));
		prepare();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void synchronousReloadFailureRestoresControlsWithoutStartingScript() throws Exception
	{
		when(livePlugins.reload(anyString())).thenThrow(new IllegalStateException("Reload unavailable"));
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();

		verify(plugins, never()).startPlugin(any());
		verify(uiBridge, never()).openConfigurationPanel(any(), any(), any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void removedScriptDoesNotReloadOrStartOldInstance() throws Exception
	{
		prepare();
		installedArtifacts.set(Collections.emptyList());
		installedPlugins.set(Collections.emptyList());
		rescan.complete(OperationResult.success("Removed"));
		flushEdt();

		verify(livePlugins, never()).reload(anyString());
		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void failedReloadDoesNotFallBackToOldInstance() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		reload.complete(OperationResult.failure("Cleanup failed"));
		flushEdt();

		verify(plugins, never()).startPlugin(any());
		verify(uiBridge, never()).openConfigurationPanel(any(), any(), any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void reloadRequiringClientRestartDoesNotStartScript() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		reload.complete(OperationResult.success("Restart required", true));
		flushEdt();

		verify(plugins, never()).startPlugin(any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void successfulReloadWithoutNewInstanceDoesNotStartOldInstance() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		reload.complete(OperationResult.success("Reloaded"));
		flushEdt();

		verify(plugins, never()).startPlugin(any());
		verify(uiBridge, never()).openConfigurationPanel(any(), any(), any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void anotherScriptStartingDuringReloadPreventsNewLaunch() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		activePlugins.set(Collections.singletonList(new OtherPlugin()));
		completeReload();

		verify(plugins, never()).startPlugin(any());
		verify(uiBridge, never()).openConfigurationPanel(any(), any(), any());
		assertErrorDialog();
		assertIdleTransition();
	}

	@Test
	public void ignoresReloadCompletionAfterControllerShutdown() throws Exception
	{
		prepare();
		rescan.complete(OperationResult.success("Refreshed"));
		flushEdt();
		SwingUtilities.invokeAndWait(controller::shutDown);
		completeReload();

		verify(plugins, never()).startPlugin(any());
		verify(uiBridge, never()).openConfigurationPanel(any(), any(), any());
	}

	private void prepare() throws Exception
	{
		ExternalScriptIdentity identity = ExternalScriptIdentity.of(
			ARTIFACT_ID, FreshPlugin.class.getName(), Paths.get(SOURCE), "Fresh script");
		SwingUtilities.invokeAndWait(() -> controller.prepareFreshScriptLaunch(identity));
	}

	private void completeReload() throws Exception
	{
		installedPlugins.set(Collections.singletonList(replacement));
		reload.complete(OperationResult.success("Reloaded"));
		flushEdt();
	}

	private void assertIdleTransition() throws Exception
	{
		assertFalse((boolean) getField(controller, "transitioning"));
		assertFalse((boolean) getField(controller, "reloadingPlugins"));
	}

	private void assertErrorDialog() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> dialogs.verify(() -> JOptionPane.showMessageDialog(
			any(), any(), anyString(), eq(JOptionPane.ERROR_MESSAGE))));
	}

	private static PluginEntry artifact(String id, String source)
	{
		PluginEntry entry = mock(PluginEntry.class);
		when(entry.getId()).thenReturn(id);
		when(entry.getSourcePath()).thenReturn(Paths.get(source).toAbsolutePath().normalize());
		when(entry.getClassNames()).thenReturn(Collections.singletonList(FreshPlugin.class.getName()));
		return entry;
	}

	private static void flushEdt() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
	}

	private static Object getField(Object target, String name) throws Exception
	{
		Field field = ExternalScriptLaunchController.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}

	private static void setField(Object target, String name, Object value) throws Exception
	{
		Field field = ExternalScriptLaunchController.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	@PluginDescriptor(name = "Fresh script", isExternal = true)
	private static final class FreshPlugin extends Plugin
	{
	}

	@PluginDescriptor(name = "Other script", isExternal = true)
	private static final class OtherPlugin extends Plugin
	{
	}

	@PluginDescriptor(name = "Same JAR sibling")
	private static final class SiblingPlugin extends Plugin
	{
	}
}
