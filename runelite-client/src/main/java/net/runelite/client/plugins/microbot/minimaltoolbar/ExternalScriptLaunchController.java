/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigDescriptor;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.events.PluginChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginInstantiationException;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.microbot.InputSelector;
import net.runelite.client.plugins.microbot.MicrobotPlugin;
import net.runelite.client.plugins.microbot.ScriptPauseController;
import net.runelite.client.plugins.microbot.externalplugins.DeferredExternalPluginCoordinator;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.OperationResult;
import net.runelite.client.plugins.microbot.externalplugins.LivePluginManager.PluginEntry;
import net.runelite.client.plugins.microbot.externalplugins.MicrobotPluginManager;
import net.runelite.client.plugins.microbot.mousespeed.MouseSpeedService;
import net.runelite.client.plugins.microbot.ui.MicrobotPluginListPanel;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.launcher.ScriptLaunchControl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class ExternalScriptLaunchController
{
	/** Outcome of a request to stop the script managed by the custom toolbar. */
	public enum StopResult
	{
		STOPPED,
		NO_RUNNING_SCRIPT,
		BUSY,
		FAILED
	}

	private static final Logger LOG = LoggerFactory.getLogger(
		ExternalScriptLaunchController.class);

	private final PluginManager pluginManager;
	private final MicrobotPluginManager microbotPluginManager;
	private final DeferredExternalPluginCoordinator livePluginManager;
	private final ConfigManager configManager;
	private final Provider<MicrobotPluginListPanel> pluginListPanelProvider;
	private final ClientToolbar clientToolbar;
	private final ClientUI clientUI;
	private final ScriptControlToolbar scriptControlToolbar;
	private final ExistingMicrobotUiBridge uiBridge =
		new ExistingMicrobotUiBridge();

	private Plugin currentPlugin;
	private Plugin lastPlugin;
	private ExternalScriptIdentity currentIdentity;
	private ExternalScriptIdentity lastIdentity;
	private boolean initialized;
	private boolean waitingForStartup;
	private long initializationGeneration;
	private boolean transitioning;
	private boolean reloadingPlugins;
	private long transitionGeneration;

	@Inject
	public ExternalScriptLaunchController(
		PluginManager pluginManager,
		MicrobotPluginManager microbotPluginManager,
		DeferredExternalPluginCoordinator livePluginManager,
		ConfigManager configManager,
		Provider<MicrobotPluginListPanel> pluginListPanelProvider,
		ClientToolbar clientToolbar,
		ClientUI clientUI,
		ScriptControlToolbar scriptControlToolbar)
	{
		this.pluginManager = pluginManager;
		this.microbotPluginManager = microbotPluginManager;
		this.livePluginManager = livePluginManager;
		this.configManager = configManager;
		this.pluginListPanelProvider = pluginListPanelProvider;
		this.clientToolbar = clientToolbar;
		this.clientUI = clientUI;
		this.scriptControlToolbar = scriptControlToolbar;
	}

	void initialize()
	{
		requireEventDispatchThread();
		if (initialized)
		{
			return;
		}
		initialized = true;
		scriptControlToolbar.setStartAction(
			this::refreshAndShowScriptSelection);
		scriptControlToolbar.setPauseAction(this::pauseCurrentScript);
		scriptControlToolbar.setResumeAction(this::resumeCurrentScript);
		scriptControlToolbar.setStopAction(this::stopCurrentScript);
		scriptControlToolbar.setRestartAction(this::restartCurrentScript);
		synchronizeWithActivePlugins();
		synchronizePauseState();
		waitingForStartup = true;
		long generation = ++initializationGeneration;
		scriptControlToolbar.setTransitioning(true);
		livePluginManager.getStartupCompletion().whenComplete((result, failure) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!initialized || generation != initializationGeneration)
				{
					return;
				}
				waitingForStartup = false;
				scriptControlToolbar.setTransitioning(transitioning);
				synchronizeWithActivePlugins();
				synchronizePauseState();
				String requestedScript = ScriptLaunchControl.consumeRequestedScript();
				if (requestedScript != null)
				{
					if (failure != null || result == null || !result.isSuccess())
					{
						LOG.error("Requested external script was not started: initial JAR loading failed.");
						return;
					}
					startRequestedScript(requestedScript);
				}
			}));
	}

	void shutDown()
	{
		requireEventDispatchThread();
		MouseSpeedService.reset();
		initialized = false;
		waitingForStartup = false;
		initializationGeneration++;
		transitionGeneration++;
		transitioning = false;
		scriptControlToolbar.setStartAction(null);
		scriptControlToolbar.setPauseAction(null);
		scriptControlToolbar.setResumeAction(null);
		scriptControlToolbar.setStopAction(null);
		scriptControlToolbar.setRestartAction(null);
		scriptControlToolbar.setTransitioning(false);
		currentPlugin = null;
		currentIdentity = null;
		reloadingPlugins = false;
	}

	void onPluginChanged(PluginChanged event)
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(() -> onPluginChanged(event));
			return;
		}

		Plugin plugin = event.getPlugin();
		if (!isExternalPlugin(plugin))
		{
			return;
		}
		if (reloadingPlugins)
		{
			return;
		}

		if (event.isLoaded())
		{
			if (currentPlugin == null)
			{
				manage(plugin);
			}
			return;
		}

		if (plugin == currentPlugin)
		{
			currentPlugin = null;
			Plugin replacement = findFirstActiveExternalPlugin();
			if (replacement == null)
			{
				scriptControlToolbar.onStopSucceeded();
			}
			else
			{
				manage(replacement);
			}
		}
	}

	void synchronizeState()
	{
		requireEventDispatchThread();
		if (!initialized)
		{
			return;
		}
		synchronizeWithActivePlugins();
		synchronizePauseState();
	}

	Plugin getCurrentPlugin()
	{
		return currentPlugin;
	}

	List<ExternalScriptListEntry> createEntries()
	{
		List<ExternalScriptListEntry> entries = new ArrayList<>();
		for (Plugin plugin : microbotPluginManager.getInstalledPlugins())
		{
			PluginDescriptor descriptor =
				plugin.getClass().getAnnotation(PluginDescriptor.class);
			if (descriptor == null
				|| !descriptor.isExternal()
				|| descriptor.hidden())
			{
				continue;
			}

			Config config = pluginManager.getPluginConfigProxy(plugin);
			ConfigDescriptor configDescriptor = config == null
				? null
				: configManager.getConfigDescriptor(config);
			String installedVersion = microbotPluginManager
				.getInstalledPluginVersion(plugin.getClass().getSimpleName())
				.orElse(descriptor.version());
			entries.add(new ExternalScriptListEntry(
				plugin,
				descriptor,
				installedVersion,
				configDescriptor != null,
				pluginManager.isPluginActive(plugin)));
		}
		entries.sort(Comparator.comparing(
			ExternalScriptListEntry::getName,
			String.CASE_INSENSITIVE_ORDER));
		return entries;
	}

	static boolean isExternalPlugin(Plugin plugin)
	{
		if (plugin == null)
		{
			return false;
		}
		PluginDescriptor descriptor =
			plugin.getClass().getAnnotation(PluginDescriptor.class);
		return descriptor != null
			&& descriptor.isExternal()
			&& !descriptor.hidden();
	}

	static List<Plugin> findRequestedScripts(
		String requestedName,
		List<Plugin> installedPlugins)
	{
		List<Plugin> matches = new ArrayList<>();
		for (Plugin plugin : installedPlugins)
		{
			PluginDescriptor descriptor =
				plugin.getClass().getAnnotation(PluginDescriptor.class);
			if (descriptor == null
				|| !descriptor.isExternal()
				|| descriptor.hidden())
			{
				continue;
			}

			String internalName = descriptor.internalName().isEmpty()
				? plugin.getClass().getSimpleName()
				: descriptor.internalName();
			if (requestedName.equals(descriptor.name())
				|| requestedName.equals(internalName))
			{
				matches.add(plugin);
			}
		}
		return matches;
	}

	private void startRequestedScript(String requestedName)
	{
		if (!beginTransition())
		{
			LOG.error(
				"Could not start requested external script '{}': another script transition is active.",
				requestedName);
			return;
		}

		reloadingPlugins = true;
		long generation = transitionGeneration;
		CompletableFuture<OperationResult> refresh;
		try
		{
			refresh = livePluginManager.rescan();
		}
		catch (RuntimeException ex)
		{
			reloadingPlugins = false;
			finishTransition();
			LOG.error(
				"Could not refresh external scripts for --script '{}'.",
				requestedName,
				ex);
			return;
		}

		refresh.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				reloadingPlugins = false;
				if (!isSuccessfulRequestedRefresh(
					requestedName, result, error))
				{
					finishTransition();
					return;
				}

				List<Plugin> matches = findRequestedScripts(
					requestedName,
					microbotPluginManager.getInstalledPlugins());
				if (matches.isEmpty())
				{
					finishTransition();
					LOG.warn(
						"No external script exactly matched --script '{}'.",
						requestedName);
					return;
				}
				if (matches.size() > 1)
				{
					finishTransition();
					LOG.error(
						"The --script value '{}' matched {} external scripts; none was started.",
						requestedName,
						matches.size());
					return;
				}

				Plugin selected = matches.get(0);
				if (currentPlugin != null
					&& currentPlugin != selected
					&& pluginManager.isPluginActive(currentPlugin))
				{
					finishTransition();
					LOG.error(
						"Could not start --script '{}': another external script is already active.",
						requestedName);
					return;
				}

				boolean started = pluginManager.isPluginActive(selected)
					|| startRequestedPlugin(selected, requestedName);
				if (started)
				{
					manage(selected);
					LOG.info(
						"Started external script requested by --script '{}'.",
						requestedName);
				}
				finishTransition();
				synchronizePauseState();
			}));
	}

	private boolean startRequestedPlugin(
		Plugin plugin,
		String requestedName)
	{
		pluginManager.setPluginEnabled(plugin, true);
		try
		{
			boolean started = pluginManager.startPlugin(plugin);
			if (!started && !pluginManager.isPluginActive(plugin))
			{
				LOG.error(
					"PluginManager did not start external script requested by --script '{}'.",
					requestedName);
				return false;
			}
			return true;
		}
		catch (PluginInstantiationException ex)
		{
			LOG.error(
				"Could not start external script requested by --script '{}'.",
				requestedName,
				ex);
			return false;
		}
	}

	private boolean isSuccessfulRequestedRefresh(
		String requestedName,
		OperationResult result,
		Throwable error)
	{
		if (error != null)
		{
			LOG.error(
				"Could not refresh external scripts for --script '{}'.",
				requestedName,
				error);
			return false;
		}
		if (result == null || !result.isSuccess())
		{
			LOG.error(
				"Could not refresh external scripts for --script '{}': {}",
				requestedName,
				result == null ? "no result" : result.getMessage());
			return false;
		}
		if (result.isNeedsRestart())
		{
			LOG.error(
				"Could not start --script '{}': the external script update requires a client restart. {}",
				requestedName,
				result.getMessage());
			return false;
		}
		return true;
	}

	private void refreshAndShowScriptSelection()
	{
		requireEventDispatchThread();
		synchronizeWithActivePlugins();
		if (currentPlugin != null || !beginTransition())
		{
			return;
		}

		reloadingPlugins = true;
		long generation = transitionGeneration;
		CompletableFuture<OperationResult> refresh;
		try
		{
			refresh = livePluginManager.rescan();
		}
		catch (RuntimeException ex)
		{
			reloadingPlugins = false;
			finishTransition();
			showError("刷新外部脚本失败", ex.getMessage());
			return;
		}

		refresh.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				reloadingPlugins = false;
				finishTransition();
				if (!isSuccessfulRefresh(
					"刷新外部脚本失败", result, error))
				{
					return;
				}
				synchronizeWithActivePlugins();
				if (currentPlugin == null)
				{
					showScriptSelection();
				}
			}));
	}

	private void showScriptSelection()
	{
		requireEventDispatchThread();

		List<ExternalScriptListEntry> entries = createEntries();
		if (entries.isEmpty())
		{
			JOptionPane.showMessageDialog(
				clientUI.getFrame(),
				"没有找到已经从 JAR 加载的外部脚本。",
				"外部脚本",
				JOptionPane.INFORMATION_MESSAGE);
			return;
		}

		Plugin selected = ExternalScriptSelectionDialog.showDialog(
			clientUI.getFrame(),
			entries);
		if (selected == null)
		{
			return;
		}

		prepareFreshScriptLaunch(ExternalScriptIdentity.find(
			selected, livePluginManager.getInstalledPlugins()));
	}

	void prepareFreshScriptLaunch(ExternalScriptIdentity identity)
	{
		requireEventDispatchThread();
		if (!initialized)
		{
			return;
		}
		if (identity == null)
		{
			showError("脚本启动失败", "无法确定脚本所属的外部 JAR，请重新选择脚本。");
			return;
		}
		synchronizeWithActivePlugins();
		if (currentPlugin != null || !beginTransition())
		{
			return;
		}

		reloadingPlugins = true;
		long generation = transitionGeneration;
		CompletableFuture<OperationResult> refresh;
		try
		{
			// The selection dialog may have been open while its JAR was updated or renamed.
			refresh = livePluginManager.rescan();
		}
		catch (RuntimeException ex)
		{
			failFreshScriptLaunch(errorMessage(ex));
			return;
		}
		refresh.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				try
				{
					if (!isSuccessfulRefresh("脚本启动失败", result, error))
					{
						finishFreshScriptLaunch();
						return;
					}
					reloadForFreshScriptLaunch(identity, generation);
				}
				catch (RuntimeException ex)
				{
					failFreshScriptLaunch(errorMessage(ex));
				}
			}));
	}

	private void reloadForFreshScriptLaunch(
		ExternalScriptIdentity identity,
		long generation)
	{
		ExternalScriptIdentity freshIdentity = resolveFreshScriptIdentity(identity);
		Plugin previous = freshIdentity == null ? null : findPlugin(freshIdentity);
		if (previous == null)
		{
			failFreshScriptLaunch("更新后的 JAR 中已不存在脚本：" + identity.getDisplayName());
			return;
		}
		PluginEntry artifact = livePluginManager.getInstalledPlugins().stream()
			.filter(freshIdentity::matches)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("所选脚本所属的 JAR 已发生变化，请重新选择脚本。"));
		if (hasRunningScript(artifact))
		{
			failFreshScriptLaunch("已有脚本正在运行，请先停止后再启动。");
			return;
		}

		// Force a new loader even when the bytes are unchanged. Use the latest artifact ID.
		CompletableFuture<OperationResult> reload = livePluginManager.reload(artifact.getId());
		reload.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				try
				{
					if (!isSuccessfulRefresh("脚本启动失败", result, error))
					{
						return;
					}
					Plugin replacement = findPlugin(freshIdentity);
					if (replacement == null || replacement == previous)
					{
						showError("脚本启动失败", "未能创建全新的脚本实例，请重新选择脚本。");
						return;
					}
					if (hasRunningScript(artifact))
					{
						showError("脚本启动失败", "已有脚本正在运行，请先停止后再启动。");
						return;
					}
					launchFreshPlugin(replacement);
				}
				catch (RuntimeException ex)
				{
					showError("脚本启动失败", errorMessage(ex));
				}
				finally
				{
					finishFreshScriptLaunch();
				}
			}));
	}

	private ExternalScriptIdentity resolveFreshScriptIdentity(ExternalScriptIdentity identity)
	{
		List<PluginEntry> artifacts = livePluginManager.getInstalledPlugins();
		Plugin candidate = findPlugin(identity);
		if (candidate != null)
		{
			return ExternalScriptIdentity.find(candidate, artifacts);
		}

		// A rename and an updated manifest can change both old identity anchors.
		// Only fall back to an unambiguous, fully qualified entry class.
		for (Plugin plugin : microbotPluginManager.getInstalledPlugins())
		{
			if (identity.matches(plugin))
			{
				if (candidate != null)
				{
					return null;
				}
				candidate = plugin;
			}
		}
		if (candidate == null)
		{
			return null;
		}
		String className = candidate.getClass().getName();
		long owners = artifacts.stream()
			.filter(entry -> entry.getClassNames().contains(className))
			.count();
		return owners == 1 ? ExternalScriptIdentity.find(candidate, artifacts) : null;
	}

	private boolean hasRunningScript(PluginEntry artifact)
	{
		return pluginManager.getActivePlugins().stream().anyMatch(plugin ->
			isExternalPlugin(plugin)
				|| artifact.getClassNames().contains(plugin.getClass().getName()));
	}

	private void failFreshScriptLaunch(String message)
	{
		finishFreshScriptLaunch();
		showError("脚本启动失败", message);
	}

	private void finishFreshScriptLaunch()
	{
		reloadingPlugins = false;
		// Reload replaces every instance in the JAR, including a previously managed sibling.
		if (lastPlugin != null
			&& !microbotPluginManager.getInstalledPlugins().contains(lastPlugin))
		{
			lastPlugin = lastIdentity == null ? null : findPlugin(lastIdentity);
			lastIdentity = ExternalScriptIdentity.find(
				lastPlugin, livePluginManager.getInstalledPlugins());
		}
		finishTransition();
		synchronizeWithActivePlugins();
		if (currentPlugin == null)
		{
			currentIdentity = null;
		}
		synchronizePauseState();
	}

	private void launchFreshPlugin(Plugin plugin)
	{
		Config config = pluginManager.getPluginConfigProxy(plugin);
		ConfigDescriptor configDescriptor = config == null
			? null
			: configManager.getConfigDescriptor(config);
		if (configDescriptor != null)
		{
			openConfiguration(plugin);
		}
		else if (startPlugin(plugin, "脚本启动失败"))
		{
			manage(plugin);
		}
	}

	private void openConfiguration(Plugin plugin)
	{
		try
		{
			uiBridge.openConfigurationPanel(
				pluginListPanelProvider.get(),
				plugin,
				clientToolbar);
		}
		catch (RuntimeException ex)
		{
			showError("无法打开脚本配置", ex.getMessage());
		}
	}

	private void pauseCurrentScript()
	{
		Plugin target = currentPlugin;
		if (target == null || !pluginManager.isPluginActive(target)
			|| !beginTransition())
		{
			return;
		}

		long generation = transitionGeneration;
		CompletableFuture<Void> transition;
		try
		{
			transition = ScriptPauseController.setPaused(true);
		}
		catch (RuntimeException ex)
		{
			finishTransition();
			showError("暂停脚本失败", ex.getMessage());
			return;
		}

		transition.whenComplete((ignored, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				finishTransition();
				if (error != null)
				{
					showError("暂停脚本失败", errorMessage(error));
				}
				else if (target == currentPlugin
					&& pluginManager.isPluginActive(target)
					&& ScriptPauseController.isPaused())
				{
					try
					{
						invokeInputSelectorAction(
							pluginManager.getActivePlugins(), true);
					}
					catch (RuntimeException ex)
					{
						showError("启用输入失败", errorMessage(ex));
					}
					scriptControlToolbar.onPauseSucceeded();
				}
			}));
	}

	private void resumeCurrentScript()
	{
		Plugin target = currentPlugin;
		if (target == null || !pluginManager.isPluginActive(target)
			|| !beginTransition())
		{
			return;
		}

		long generation = transitionGeneration;
		CompletableFuture<Void> transition;
		try
		{
			transition = ScriptPauseController.setPaused(false);
		}
		catch (RuntimeException ex)
		{
			finishTransition();
			showError("继续脚本失败", ex.getMessage());
			return;
		}

		transition.whenComplete((ignored, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				finishTransition();
				if (error != null)
				{
					showError("继续脚本失败", errorMessage(error));
				}
				else if (target == currentPlugin
					&& pluginManager.isPluginActive(target)
					&& !ScriptPauseController.isPaused())
				{
					try
					{
						invokeInputSelectorAction(
							pluginManager.getActivePlugins(), false);
					}
					catch (RuntimeException ex)
					{
						showError("禁用输入失败", errorMessage(ex));
					}
					scriptControlToolbar.onResumeSucceeded();
				}
			}));
	}

	static void invokeInputSelectorAction(
		Iterable<? extends Plugin> activePlugins,
		boolean enable)
	{
		MicrobotPlugin microbotPlugin = null;
		for (Plugin plugin : activePlugins)
		{
			if (plugin instanceof MicrobotPlugin)
			{
				microbotPlugin = (MicrobotPlugin) plugin;
				break;
			}
		}
		if (microbotPlugin == null)
		{
			throw new IllegalStateException(
				"Microbot plugin is not active; input control is unavailable.");
		}

		InputSelector inputSelector = findInputSelector(microbotPlugin);
		if (inputSelector == null)
		{
			throw new IllegalStateException(
				"Input selector is not initialized.");
		}
		if (enable)
		{
			inputSelector.enableClick();
		}
		else
		{
			inputSelector.disableClick();
		}
	}

	private static InputSelector findInputSelector(MicrobotPlugin microbotPlugin)
	{
		for (Class<?> type = microbotPlugin.getClass();
			type != null;
			type = type.getSuperclass())
		{
			for (Field field : type.getDeclaredFields())
			{
				if (!InputSelector.class.isAssignableFrom(field.getType()))
				{
					continue;
				}
				try
				{
					if (!field.trySetAccessible())
					{
						throw new IllegalStateException(
							"Input selector is not accessible.");
					}
					return (InputSelector) field.get(microbotPlugin);
				}
				catch (IllegalAccessException ex)
				{
					throw new IllegalStateException(
						"Could not access the input selector.", ex);
				}
			}
		}
		return null;
	}

	/**
	 * Requests the same stop operation as the custom script toolbar's Stop button.
	 * The request is marshalled to the Swing event thread and the future completes
	 * after the script and toolbar state have been updated. Scripts should observe
	 * the future asynchronously instead of waiting on the client or Swing thread.
	 * Scripts can obtain this controller through
	 * {@code Microbot.getInjector().getInstance(ExternalScriptLaunchController.class)}.
	 *
	 * @return the stop outcome, or a failed future if the request could not be queued
	 */
	public CompletableFuture<StopResult> stopCurrentScriptAsync()
	{
		CompletableFuture<StopResult> result = new CompletableFuture<>();
		Runnable request = () ->
		{
			try
			{
				stopCurrentScript(result);
			}
			catch (RuntimeException ex)
			{
				result.completeExceptionally(ex);
			}
		};
		if (SwingUtilities.isEventDispatchThread())
		{
			request.run();
		}
		else
		{
			try
			{
				SwingUtilities.invokeLater(request);
			}
			catch (RuntimeException ex)
			{
				result.completeExceptionally(ex);
			}
		}
		return result;
	}

	private void stopCurrentScript()
	{
		stopCurrentScript(null);
	}

	private void stopCurrentScript(CompletableFuture<StopResult> result)
	{
		Plugin target = currentPlugin;
		if (target == null)
		{
			completeStopRequest(result, StopResult.NO_RUNNING_SCRIPT);
			return;
		}
		if (!beginTransition())
		{
			completeStopRequest(result, StopResult.BUSY);
			return;
		}
		runAfterResume(
			"停止脚本失败",
			() -> stopPlugin(target),
			result);
	}

	private void restartCurrentScript()
	{
		Plugin target = selectRestartTarget(currentPlugin, lastPlugin);
		ExternalScriptIdentity resolvedIdentity = currentPlugin == null
			? lastIdentity
			: currentIdentity;
		if (resolvedIdentity == null && target != null)
		{
			resolvedIdentity = ExternalScriptIdentity.find(
				target,
				livePluginManager.getInstalledPlugins());
		}
		final ExternalScriptIdentity identity = resolvedIdentity;
		if (target == null || identity == null || !beginTransition())
		{
			if (target != null && identity == null)
			{
				showError(
					"重启脚本失败",
					"无法确定脚本所属的外部 JAR，请重新选择脚本。");
			}
			return;
		}

		long generation = transitionGeneration;
		MouseSpeedService.reset();
		CompletableFuture<Void> resume;
		try
		{
			resume = ScriptPauseController.isPaused()
				? ScriptPauseController.setPaused(false)
				: CompletableFuture.completedFuture(null);
		}
		catch (RuntimeException ex)
		{
			finishTransition();
			showError("重启脚本失败", ex.getMessage());
			return;
		}

		resume.whenComplete((ignored, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				if (error != null)
				{
					finishTransition();
					synchronizeWithActivePlugins();
					synchronizePauseState();
					showError("重启脚本失败", errorMessage(error));
					return;
				}

				rescanScriptForRestart(target, identity, generation);
			}));
	}

	private void rescanScriptForRestart(
		Plugin target,
		ExternalScriptIdentity identity,
		long generation)
	{
		reloadingPlugins = true;
		CompletableFuture<OperationResult> refresh;
		try
		{
			refresh = livePluginManager.rescan();
		}
		catch (RuntimeException ex)
		{
			reloadingPlugins = false;
			finishTransition();
			synchronizeWithActivePlugins();
			synchronizePauseState();
			showError("重启脚本失败", ex.getMessage());
			return;
		}

		refresh.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}

				Plugin replacement = findPlugin(identity);
				if (pluginWasReplacedByRescan(target, replacement))
				{
					// Rescan already loaded the updated artifact and preserved the old
					// plugin's enabled/running state. Avoid loading it a second time.
					reloadingPlugins = false;
					completeRestart(replacement);
					return;
				}

				if (!isSuccessfulRefresh("重启脚本失败", result, error))
				{
					reloadingPlugins = false;
					finishTransition();
					synchronizeWithActivePlugins();
					synchronizePauseState();
					return;
				}

				if (replacement == null)
				{
					reloadingPlugins = false;
					failRestartForMissingScript(identity);
					return;
				}

				// The installed instance did not change, so this is an ordinary
				// restart rather than an update discovered by the rescan.
				reloadScriptForRestart(identity, generation);
			}));
	}

	private void reloadScriptForRestart(
		ExternalScriptIdentity identity,
		long generation)
	{
		reloadingPlugins = true;
		CompletableFuture<OperationResult> reload;
		try
		{
			reload = livePluginManager.reload(identity.getArtifactId());
		}
		catch (RuntimeException ex)
		{
			reloadingPlugins = false;
			finishTransition();
			synchronizeWithActivePlugins();
			synchronizePauseState();
			showError("重启脚本失败", ex.getMessage());
			return;
		}

		reload.whenComplete((result, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					return;
				}
				reloadingPlugins = false;
				if (!isSuccessfulRefresh(
					"重启脚本失败", result, error))
				{
					finishTransition();
					synchronizeWithActivePlugins();
					synchronizePauseState();
					return;
				}

				Plugin replacement = findPlugin(identity);
				if (replacement == null)
				{
					failRestartForMissingScript(identity);
					return;
				}

				completeRestart(replacement);
			}));
	}

	private void completeRestart(Plugin replacement)
	{
		boolean running = pluginManager.isPluginActive(replacement)
			|| startPlugin(replacement, "重启脚本失败");
		if (running)
		{
			manage(replacement);
			scriptControlToolbar.onRestartSucceeded();
		}
		finishTransition();
		synchronizeWithActivePlugins();
		synchronizePauseState();
	}

	private void failRestartForMissingScript(ExternalScriptIdentity identity)
	{
		currentPlugin = null;
		currentIdentity = null;
		finishTransition();
		scriptControlToolbar.onStopSucceeded();
		showError(
			"重启脚本失败",
			"更新后的 JAR 中已不存在脚本：" + identity.getDisplayName());
	}

	static boolean pluginWasReplacedByRescan(Plugin original, Plugin replacement)
	{
		return replacement != null && replacement != original;
	}

	private void runAfterResume(
		String failureTitle,
		BooleanSupplier action,
		CompletableFuture<StopResult> result)
	{
		long generation = transitionGeneration;
		CompletableFuture<Void> resume;
		try
		{
			resume = ScriptPauseController.isPaused()
				? ScriptPauseController.setPaused(false)
				: CompletableFuture.completedFuture(null);
		}
		catch (RuntimeException ex)
		{
			finishTransition();
			showError(failureTitle, ex.getMessage());
			completeStopRequest(result, StopResult.FAILED);
			return;
		}

		resume.whenComplete((ignored, error) ->
			SwingUtilities.invokeLater(() ->
			{
				if (!isCurrentTransition(generation))
				{
					completeStopRequest(result, StopResult.FAILED);
					return;
				}
				if (error != null)
				{
					finishTransition();
					showError(failureTitle, errorMessage(error));
					completeStopRequest(result, StopResult.FAILED);
					return;
				}
				boolean stopped = false;
				try
				{
					stopped = action.getAsBoolean();
				}
				catch (RuntimeException ex)
				{
					showError(failureTitle, errorMessage(ex));
				}
				finally
				{
					finishTransition();
					synchronizeWithActivePlugins();
					synchronizePauseState();
				}
				completeStopRequest(
					result,
					stopped ? StopResult.STOPPED : StopResult.FAILED);
			}));
	}

	private boolean stopPlugin(Plugin plugin)
	{
		MouseSpeedService.reset();
		pluginManager.setPluginEnabled(plugin, false);
		try
		{
			boolean stopped = pluginManager.stopPlugin(plugin);
			if (!stopped && pluginManager.isPluginActive(plugin))
			{
				showError("停止脚本失败", "插件管理器没有停止当前脚本。");
				return false;
			}
			return !pluginManager.isPluginActive(plugin);
		}
		catch (PluginInstantiationException ex)
		{
			showError("停止脚本失败", ex.getMessage());
			return false;
		}
	}

	private static void completeStopRequest(
		CompletableFuture<StopResult> result,
		StopResult stopResult)
	{
		if (result != null)
		{
			if (SwingUtilities.isEventDispatchThread())
			{
				result.completeAsync(() -> stopResult);
			}
			else
			{
				result.complete(stopResult);
			}
		}
	}

	private boolean startPlugin(Plugin plugin, String failureTitle)
	{
		MouseSpeedService.reset();
		pluginManager.setPluginEnabled(plugin, true);
		try
		{
			boolean started = pluginManager.startPlugin(plugin);
			if (!started && !pluginManager.isPluginActive(plugin))
			{
				showError(
					failureTitle,
					"插件管理器没有启动更新后的脚本。");
				return false;
			}
			return true;
		}
		catch (PluginInstantiationException ex)
		{
			showError(failureTitle, ex.getMessage());
			return false;
		}
	}

	private void synchronizeWithActivePlugins()
	{
		if (currentPlugin != null
			&& pluginManager.isPluginActive(currentPlugin))
		{
			return;
		}

		currentPlugin = null;
		Plugin active = findFirstActiveExternalPlugin();
		if (active != null)
		{
			manage(active);
		}
		else
		{
			if (scriptControlToolbar.getState() != ScriptControlState.IDLE)
			{
				scriptControlToolbar.onStopSucceeded();
			}
		}
	}

	private void synchronizePauseState()
	{
		if (currentPlugin == null || transitioning)
		{
			return;
		}
		if (ScriptPauseController.isPaused())
		{
			if (scriptControlToolbar.getState() != ScriptControlState.PAUSED)
			{
				scriptControlToolbar.onPauseSucceeded();
			}
		}
		else if (scriptControlToolbar.getState() != ScriptControlState.RUNNING)
		{
			scriptControlToolbar.onResumeSucceeded();
		}
	}

	private Plugin findFirstActiveExternalPlugin()
	{
		return pluginManager.getActivePlugins().stream()
			.filter(ExternalScriptLaunchController::isExternalPlugin)
			.findFirst()
			.orElse(null);
	}

	private void manage(Plugin plugin)
	{
		currentPlugin = plugin;
		lastPlugin = plugin;
		ExternalScriptIdentity identity = ExternalScriptIdentity.find(
			plugin,
			livePluginManager.getInstalledPlugins());
		currentIdentity = identity;
		if (identity != null)
		{
			lastIdentity = identity;
		}
		scriptControlToolbar.onStartSucceeded();
		if (ScriptPauseController.isPaused())
		{
			scriptControlToolbar.onPauseSucceeded();
		}
	}

	private Plugin findPlugin(ExternalScriptIdentity identity)
	{
		PluginEntry artifact = livePluginManager.getInstalledPlugins().stream()
			.filter(identity::matches)
			.findFirst()
			.orElse(null);
		if (artifact == null)
		{
			return null;
		}
		return microbotPluginManager.getInstalledPlugins().stream()
			.filter(identity::matches)
			.findFirst()
			.orElse(null);
	}

	private boolean isSuccessfulRefresh(
		String failureTitle,
		OperationResult result,
		Throwable error)
	{
		if (error != null)
		{
			showError(failureTitle, errorMessage(error));
			return false;
		}
		if (result == null || !result.isSuccess())
		{
			showError(
				failureTitle,
				result == null ? "外部脚本刷新没有返回结果。"
					: result.getMessage());
			return false;
		}
		if (result.isNeedsRestart())
		{
			showError(
				failureTitle,
				"外部脚本更新需要重启客户端后才能生效。\n"
					+ result.getMessage());
			return false;
		}
		return true;
	}

	static Plugin selectRestartTarget(
		Plugin currentPlugin,
		Plugin lastPlugin)
	{
		return currentPlugin == null ? lastPlugin : currentPlugin;
	}

	private boolean beginTransition()
	{
		if (!initialized || waitingForStartup || transitioning)
		{
			return false;
		}
		transitioning = true;
		transitionGeneration++;
		scriptControlToolbar.setTransitioning(true);
		return true;
	}

	private void finishTransition()
	{
		transitioning = false;
		scriptControlToolbar.setTransitioning(false);
	}

	private boolean isCurrentTransition(long generation)
	{
		return initialized
			&& transitioning
			&& transitionGeneration == generation;
	}

	private static String errorMessage(Throwable error)
	{
		Throwable cause = error.getCause() == null ? error : error.getCause();
		return cause.getMessage();
	}

	private void showError(String title, String message)
	{
		JOptionPane.showMessageDialog(
			clientUI.getFrame(),
			message == null || message.isEmpty() ? "未知错误" : message,
			title,
			JOptionPane.ERROR_MESSAGE);
	}

	private static void requireEventDispatchThread()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException(
				"External script launch must run on the EDT");
		}
	}
}
