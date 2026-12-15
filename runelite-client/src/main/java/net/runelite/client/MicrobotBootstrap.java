/*
 * Copyright (c) 2016-2017, Adam <Adam@sigterm.info>
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package net.runelite.client;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.google.common.base.MoreObjects;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.util.Modules;
import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.function.Supplier;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import joptsimple.ArgumentAcceptingOptionSpec;
import joptsimple.OptionParser;
import joptsimple.OptionSet;
import joptsimple.OptionSpec;
import joptsimple.ValueConversionException;
import joptsimple.ValueConverter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.client.launcher.DeferredExternalPluginsModule;
import net.runelite.client.plugins.microbot.Microbot;
import net.runelite.client.plugins.microbot.recovery.RecoveryPrompt;
import net.runelite.client.plugins.microbot.recovery.StartupRecovery;
import net.runelite.client.proxy.ProxyChecker;
import net.runelite.client.proxy.ProxyConfiguration;
import net.runelite.client.rs.ClientLoader;
import net.runelite.client.ui.ClientUI;
import net.runelite.client.ui.FatalErrorDialog;
import net.runelite.client.ui.SplashScreen;
import net.runelite.client.util.CrashReportFormatter;
import net.runelite.http.api.RuneLiteAPI;
import okhttp3.OkHttpClient;
import org.slf4j.LoggerFactory;

/**
 * Owns entry-point setup so custom dependency bindings can be installed before core startup.
 * RuneLite still owns the complete client lifecycle through its existing public start method.
 *
 * <p>The command-line contract mirrors RuneLite.main; its contract test detects option drift.
 */
@Slf4j
public final class MicrobotBootstrap
{
	private MicrobotBootstrap()
	{
	}

	public static void main(String[] args) throws Exception
	{
		start(args);
	}

	/** Returns false when help was printed or the client did not finish starting. */
	public static boolean start(String[] args) throws Exception
	{
		validateJavaVersion();
		Locale.setDefault(Locale.ENGLISH);
		ParsedArguments parsed = parseArguments(args);
		OptionSet options = parsed.options;
		if (options.has("help"))
		{
			parsed.parser.printHelpOn(System.out);
			return false;
		}

		Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
		logger.setLevel(options.has("debug") ? Level.DEBUG : Level.INFO);
		boolean startupFailed = false;
		try
		{
			cleanLaunchFiles(options);
			ProxyConfiguration.setupProxy(options, parsed.proxyInfo);
			Thread.setDefaultUncaughtExceptionHandler((thread, throwable) ->
			{
				log.error("Uncaught exception:", throwable);
				if (throwable instanceof AbstractMethodError)
				{
					log.error("Classes are out of date; rebuild the client.");
				}
			});

			OkHttpClient httpClient = RuneLite.buildHttpClient(options.has("insecure-skip-tls-verification"));
			RuneLiteAPI.CLIENT = httpClient;
			SplashScreen.init();
			SplashScreen.stage(0, "Setting up proxy", "Testing proxy address...");
			if (options.has(parsed.proxyInfo))
			{
				String ip = ProxyChecker.getDetectedIp(httpClient);
				if (ip.isEmpty())
				{
					Microbot.showMessage("Failed to detect external IP address, check your proxy settings. \n\n"
						+ " Make sure to use the format scheme://user:pass@host:port");
					return false;
				}
				ClientUI.proxyMessage = "Proxy enabled (IP " + ip + ")";
			}

			boolean safeMode = StartupRecovery.install(RuneLite.RUNELITE_DIR,
				RuneLiteProperties.getMicrobotVersion(), options.has("safe-mode"),
				RecoveryPrompt.isEnabled(), new RecoveryPrompt()).isSafeMode();
			SplashScreen.stage(0, "Preparing RuneScape", "");
			boolean developerMode = developerMode(options, RuneLiteProperties.getLauncherVersion());
			if (developerMode && !assertionsEnabled())
			{
				SwingUtilities.invokeLater(() ->
					new FatalErrorDialog("Developers should enable assertions; Add `-ea` to your JVM arguments`")
						.addHelpButtons()
						.addBuildingGuide()
						.open());
				return false;
			}

			RuntimeConfigLoader runtimeConfigLoader = new RuntimeConfigLoader(httpClient);
			ClientLoader clientLoader = new ClientLoader(httpClient, runtimeConfigLoader,
				(String) options.valueOf("jav_config"), (String) options.valueOf("profile"));
			new Thread(() ->
			{
				clientLoader.get();
				ClassPreloader.preload();
			}, "Preloader").start();

			// Both ordinary arguments and VM properties can contain proxy/session credentials.
			log.info("RuneLite {} (launcher version {}) starting up with {} launch arguments",
				RuneLiteProperties.getVersion(),
				MoreObjects.firstNonNull(RuneLiteProperties.getLauncherVersion(), "unknown"), args.length);
			long started = System.currentTimeMillis();
			Injector injector = createInjector(createRuneLiteModule(parsed, httpClient, clientLoader,
				runtimeConfigLoader, developerMode, safeMode));
			RuneLite.setInjector(injector);
			injector.getInstance(RuneLite.class).start();
			log.info("Client initialization took {}ms. Uptime: {}ms",
				System.currentTimeMillis() - started, ManagementFactory.getRuntimeMXBean().getUptime());
			return true;
		}
		catch (Exception | LinkageError failure)
		{
			startupFailed = true;
			log.error("Failure during startup ({})", failure.getClass().getSimpleName());
			StartupRecovery.startupFailed(failure);
			String summary = CrashReportFormatter.summarize(failure);
			String details = CrashReportFormatter.buildReport(failure);
			SwingUtilities.invokeLater(() ->
			{
				if (SplashScreen.isOpen())
				{
					SplashScreen.showError("Microbot failed to start", summary, details);
				}
				else
				{
					new FatalErrorDialog("Microbot has encountered an unexpected error during startup.")
						.setContent(details)
						.addCopyButton("Copy error details")
						.addHelpButtons()
						.open();
				}
			});
			return false;
		}
		finally
		{
			if (!startupFailed)
			{
				SplashScreen.stop();
			}
		}
	}

	static ParsedArguments parseArguments(String[] args)
	{
		return new ParsedArguments(args);
	}

	static boolean developerMode(OptionSet options, String launcherVersion)
	{
		return options.has("developer-mode") && launcherVersion == null;
	}

	static boolean assertionsEnabled()
	{
		boolean enabled = false;
		assert enabled = true;
		return enabled;
	}

	static RuneLiteModule createRuneLiteModule(ParsedArguments parsed, OkHttpClient httpClient,
		Supplier<Client> clientLoader, RuntimeConfigLoader configLoader, boolean developerMode, boolean safeMode)
	{
		OptionSet options = parsed.options;
		return new RuneLiteModule(httpClient, clientLoader, configLoader, developerMode, safeMode,
			options.has("disable-telemetry"), options.has("disable-walker-update"),
			options.valueOf(parsed.sessionfile), (String) options.valueOf("profile"),
			(String) options.valueOf("character"), options.has(parsed.insecureWriteCredentials),
			options.has("noupdate"));
	}

	static Module applicationModule(Module coreModule)
	{
		return Modules.override(coreModule).with(new DeferredExternalPluginsModule());
	}

	static Injector createInjector(Module coreModule)
	{
		return Guice.createInjector(applicationModule(coreModule));
	}

	static final class ParsedArguments
	{
		final OptionParser parser = new OptionParser(false);
		final OptionSet options;
		final ArgumentAcceptingOptionSpec<String> proxyInfo;
		final ArgumentAcceptingOptionSpec<File> sessionfile;
		final OptionSpec<Void> insecureWriteCredentials;

		private ParsedArguments(String[] args)
		{
			parser.accepts("clean-jagex-launcher", "Enable jagex launcher");
			parser.accepts("developer-mode", "Enable developer tools");
			parser.accepts("debug", "Show extra debugging output");
			parser.accepts("safe-mode", "Disables external plugins and the GPU plugin");
			parser.accepts("insecure-skip-tls-verification", "Disables TLS verification");
			parser.accepts("jav_config", "jav_config url").withRequiredArg()
				.defaultsTo(RuneLiteProperties.getJavConfig());
			parser.accepts("disable-telemetry", "Disable telemetry");
			parser.accepts("disable-walker-update", "Disable updates for the static walker");
			parser.accepts("profile", "Configuration profile to use").withRequiredArg();
			parser.accepts("character", "Character name to use").withRequiredArg();
			parser.accepts("noupdate", "Skips the launcher update");
			parser.accepts("clean-randomdat", "Clean random dat file");
			proxyInfo = parser.accepts("proxy", "Use a specified proxy. Format: scheme://user:pass@host:port")
				.withRequiredArg().ofType(String.class);
			sessionfile = parser.accepts("sessionfile", "Use a specified session file")
				.withRequiredArg().withValuesConvertedBy(new SessionFileConverter(RuneLite.RUNELITE_DIR))
				.defaultsTo(RuneLite.DEFAULT_SESSION_FILE);
			insecureWriteCredentials = parser.accepts("insecure-write-credentials",
				"Dump authentication tokens from the Jagex Launcher to a text file to be used for development");
			parser.accepts("help", "Show this text").forHelp();
			options = parser.parse(args);
		}
	}

	static final class SessionFileConverter implements ValueConverter<File>
	{
		private final File runeLiteDirectory;

		SessionFileConverter(File runeLiteDirectory)
		{
			this.runeLiteDirectory = runeLiteDirectory;
		}

		@Override
		public File convert(String fileName)
		{
			File file = Paths.get(fileName).isAbsolute() || fileName.startsWith("./") || fileName.startsWith(".\\")
				? new File(fileName) : new File(runeLiteDirectory, fileName);
			if (file.exists() && (!file.isFile() || !file.canWrite()))
			{
				throw new ValueConversionException(String.format("File %s is not accessible", file.getAbsolutePath()));
			}
			return file;
		}

		@Override
		public Class<? extends File> valueType()
		{
			return File.class;
		}

		@Override
		public String valuePattern()
		{
			return null;
		}
	}

	private static void cleanLaunchFiles(OptionSet options)
	{
		if (options.has("clean-jagex-launcher"))
		{
			System.out.println("clean-jagex-launcher is enabled; removing credentials.properties.");
			File credentials = new File(RuneLite.RUNELITE_DIR, "credentials.properties");
			System.out.println(credentials.delete() ? "Credentials file deleted." : "Credentials file was not found.");
		}
		if (options.has("clean-randomdat"))
		{
			File randomDat = new File(System.getProperty("user.home"), "random.dat");
			if (randomDat.exists() && !randomDat.delete())
			{
				System.err.println("Failed to delete random.dat");
			}
			try
			{
				if (randomDat.createNewFile())
				{
					if (!randomDat.setReadOnly())
					{
						System.err.println("Failed to set random.dat to read-only");
					}
				}
				else
				{
					System.err.println("Failed to create new random.dat file");
				}
			}
			catch (IOException failure)
			{
				log.warn("Unable to create random.dat ({})", failure.getClass().getSimpleName());
			}
		}
	}

	private static void validateJavaVersion()
	{
		String version = System.getProperty("java.version");
		if (majorJavaVersion(version) >= 11)
		{
			return;
		}
		JOptionPane.showMessageDialog(null,
			"Your Java version is " + version + ".\nThis application requires Java 11 or higher."
				+ "The application might not work correctly!\n\n"
				+ "A webpage will now open where you can download the latest Java version.",
			"Unsupported Java Version", JOptionPane.ERROR_MESSAGE);
		if (Desktop.isDesktopSupported())
		{
			String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
			String platform = os.contains("win") ? "windows" : os.contains("mac") ? "mac"
				: os.contains("nux") || os.contains("nix") ? "linux" : null;
			String download = "https://www.oracle.com/java/technologies/downloads/"
				+ (platform == null ? "" : "#jdk23-" + platform);
			try
			{
				Desktop.getDesktop().browse(URI.create(download));
			}
			catch (Exception failure)
			{
				log.warn("Unable to open Java download page ({})", failure.getClass().getSimpleName());
			}
		}
	}

	static int majorJavaVersion(String version)
	{
		try
		{
			return Integer.parseInt(version.startsWith("1.") ? version.split("\\.")[1] : version.split("\\.")[0]);
		}
		catch (NumberFormatException failure)
		{
			return -1;
		}
	}
}
