/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package net.runelite.client.rs;

import com.jagex.oldscape.pub.RefreshAccessTokenRequester;
import com.jagex.oldscape.pub.RefreshAccessTokenResponse;
import java.io.IOException;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;

@Slf4j
public final class JagexOAuthCredentials implements AutoCloseable
{
	static final String CREDENTIALS_PATH_PROPERTY = "runelite.credentials.path";
	static final String ACCESS_TOKEN_PROPERTY = "JX_ACCESS_TOKEN";
	static final String REFRESH_TOKEN_PROPERTY = "JX_REFRESH_TOKEN";
	static final String CREDENTIALS_DIRECTORY = "oauth-credentials";

	private final Path credentialsFile;
	private final FileChannel lockChannel;
	private final FileLock fileLock;
	private final String previousCredentialsPath;
	private final JagexOAuthClient oauthClient;
	private final ExecutorService refreshExecutor;
	private final AtomicBoolean bypassInitialClientRefresh = new AtomicBoolean(true);
	private final RefreshAccessTokenRequester refreshTokenRequester = this::requestRefresh;

	private volatile JagexOAuthClient.TokenPair currentTokenPair;
	private volatile boolean closed;

	private JagexOAuthCredentials(
		Path credentialsFile,
		FileChannel lockChannel,
		FileLock fileLock,
		@Nullable String previousCredentialsPath,
		JagexOAuthClient oauthClient,
		JagexOAuthClient.TokenPair currentTokenPair)
	{
		this.credentialsFile = credentialsFile;
		this.lockChannel = lockChannel;
		this.fileLock = fileLock;
		this.previousCredentialsPath = previousCredentialsPath;
		this.oauthClient = oauthClient;
		this.currentTokenPair = currentTokenPair;
		this.refreshExecutor = Executors.newSingleThreadExecutor(runnable ->
		{
			Thread thread = new Thread(runnable, "Jagex OAuth refresh");
			thread.setDaemon(true);
			return thread;
		});
	}

	public static JagexOAuthCredentials install(
		Path runeLiteDirectory,
		OkHttpClient httpClient,
		String commandLineAccessToken,
		String commandLineRefreshToken,
		String characterId) throws IOException
	{
		return install(
			runeLiteDirectory,
			new JagexOAuthClient(httpClient),
			commandLineAccessToken,
			commandLineRefreshToken,
			characterId);
	}

	static JagexOAuthCredentials install(
		Path runeLiteDirectory,
		JagexOAuthClient oauthClient,
		String commandLineAccessToken,
		String commandLineRefreshToken,
		String characterId) throws IOException
	{
		validateCharacterId(characterId);
		validateToken(commandLineAccessToken, "--access-token");
		validateToken(commandLineRefreshToken, "--refresh-token");

		Path normalizedRuneLiteDirectory = runeLiteDirectory.toAbsolutePath().normalize();
		Path credentialsDirectory = normalizedRuneLiteDirectory.resolve(CREDENTIALS_DIRECTORY);
		Path credentialsFile = credentialsDirectory.resolve(characterId + ".properties");
		Path lockFile = credentialsDirectory.resolve(characterId + ".lock");

		FileChannel lockChannel = null;
		FileLock fileLock = null;
		String previousCredentialsPath = null;
		boolean credentialsPathInstalled = false;
		try
		{
			Files.createDirectories(credentialsDirectory);
			setOwnerOnlyPermissions(credentialsDirectory, true);
			lockChannel = FileChannel.open(
				lockFile,
				StandardOpenOption.CREATE,
				StandardOpenOption.WRITE);
			setOwnerOnlyPermissions(lockFile, false);
			try
			{
				fileLock = lockChannel.tryLock();
			}
			catch (OverlappingFileLockException ex)
			{
				throw new SanitizedIOException("OAuth credential lock is already held");
			}
			if (fileLock == null)
			{
				throw new SanitizedIOException("OAuth credential lock is already held");
			}

			JagexOAuthClient.TokenPair tokenPair = resolveCredentials(
				credentialsFile,
				oauthClient,
				new JagexOAuthClient.TokenPair(commandLineAccessToken, commandLineRefreshToken));
			setOwnerOnlyPermissions(credentialsFile, false);

			String relativeCredentialsPath = normalizedRuneLiteDirectory
				.relativize(credentialsFile.toAbsolutePath().normalize())
				.toString();
			previousCredentialsPath = System.setProperty(
				CREDENTIALS_PATH_PROPERTY,
				relativeCredentialsPath);
			credentialsPathInstalled = true;

			return new JagexOAuthCredentials(
				credentialsFile,
				lockChannel,
				fileLock,
				previousCredentialsPath,
				oauthClient,
				tokenPair);
		}
		catch (SanitizedIOException ex)
		{
			restoreCredentialsPath(credentialsPathInstalled, previousCredentialsPath, credentialsFile);
			closeLock(fileLock, lockChannel);
			throw ex;
		}
		catch (IOException | RuntimeException ex)
		{
			restoreCredentialsPath(credentialsPathInstalled, previousCredentialsPath, credentialsFile);
			closeLock(fileLock, lockChannel);
			throw new SanitizedIOException("OAuth credential setup failed (category: filesystem)");
		}
	}

	private static JagexOAuthClient.TokenPair resolveCredentials(
		Path credentialsFile,
		JagexOAuthClient oauthClient,
		JagexOAuthClient.TokenPair commandLineCredentials) throws IOException
	{
		LoadedCredentials localCredentials = readLocalCredentials(credentialsFile);
		if (localCredentials != null)
		{
			JagexOAuthClient.AccessTokenResult accessResult = oauthClient.validateAccessToken(
				localCredentials.tokenPair.getAccessToken());
			if (accessResult.isValid())
			{
				log.info("OAuth credentials selected (source: local, method: access_token)");
				if (!localCredentials.normalized)
				{
					writeCredentialsAtomically(credentialsFile, localCredentials.tokenPair);
				}
				return localCredentials.tokenPair;
			}
			logFailure(
				"local",
				"access_token",
				accessResult.getFailureCategory(),
				accessResult.getHttpStatus(),
				accessResult.getErrorCode());

			JagexOAuthClient.TokenRefreshResult refreshResult = oauthClient.refreshTokens(
				localCredentials.tokenPair.getRefreshToken());
			if (refreshResult.isSuccess())
			{
				JagexOAuthClient.TokenPair refreshed = refreshResult.getTokenPair();
				writeCredentialsAtomically(credentialsFile, refreshed);
				log.info("OAuth credentials selected (source: local, method: refresh_token)");
				return refreshed;
			}
			logFailure(
				"local",
				"refresh_token",
				refreshResult.getFailureCategory(),
				refreshResult.getHttpStatus(),
				refreshResult.getErrorCode());
		}

		JagexOAuthClient.AccessTokenResult accessResult = oauthClient.validateAccessToken(
			commandLineCredentials.getAccessToken());
		if (accessResult.isValid())
		{
			writeCredentialsAtomically(credentialsFile, commandLineCredentials);
			log.info("OAuth credentials selected (source: command_line, method: access_token)");
			return commandLineCredentials;
		}
		logFailure(
			"command_line",
			"access_token",
			accessResult.getFailureCategory(),
			accessResult.getHttpStatus(),
			accessResult.getErrorCode());

		JagexOAuthClient.TokenRefreshResult refreshResult = oauthClient.refreshTokens(
			commandLineCredentials.getRefreshToken());
		if (refreshResult.isSuccess())
		{
			JagexOAuthClient.TokenPair refreshed = refreshResult.getTokenPair();
			writeCredentialsAtomically(credentialsFile, refreshed);
			log.info("OAuth credentials selected (source: command_line, method: refresh_token)");
			return refreshed;
		}
		logFailure(
			"command_line",
			"refresh_token",
			refreshResult.getFailureCategory(),
			refreshResult.getHttpStatus(),
			refreshResult.getErrorCode());
		throw new SanitizedIOException(formatAuthenticationFailure(refreshResult));
	}

	@Nullable
	private static LoadedCredentials readLocalCredentials(Path credentialsFile)
	{
		if (!Files.exists(credentialsFile, LinkOption.NOFOLLOW_LINKS))
		{
			return null;
		}
		if (!Files.isRegularFile(credentialsFile, LinkOption.NOFOLLOW_LINKS))
		{
			log.warn("OAuth credential attempt failed (source: local, method: load, category: invalid_file)");
			return null;
		}

		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(credentialsFile, StandardCharsets.UTF_8))
		{
			properties.load(reader);
		}
		catch (IOException | IllegalArgumentException ex)
		{
			log.warn("OAuth credential attempt failed (source: local, method: load, category: filesystem)");
			return null;
		}

		String accessToken = properties.getProperty(ACCESS_TOKEN_PROPERTY);
		String refreshToken = properties.getProperty(REFRESH_TOKEN_PROPERTY);
		if (!isTokenValid(accessToken) || !isTokenValid(refreshToken))
		{
			log.warn("OAuth credential attempt failed (source: local, method: load, category: invalid_format)");
			return null;
		}

		Set<String> propertyNames = properties.stringPropertyNames();
		boolean normalized = propertyNames.size() == 2
			&& propertyNames.contains(ACCESS_TOKEN_PROPERTY)
			&& propertyNames.contains(REFRESH_TOKEN_PROPERTY);
		return new LoadedCredentials(
			new JagexOAuthClient.TokenPair(accessToken, refreshToken),
			normalized);
	}

	private static void writeCredentialsAtomically(
		Path credentialsFile,
		JagexOAuthClient.TokenPair tokenPair) throws IOException
	{
		Path temporaryFile;
		try
		{
			temporaryFile = Files.createTempFile(
				credentialsFile.getParent(),
				".oauth-credentials-",
				".tmp");
		}
		catch (IOException ex)
		{
			throw new SanitizedIOException("OAuth credential persistence failed (category: filesystem)");
		}

		try
		{
			setOwnerOnlyPermissions(temporaryFile, false);
			String content = ACCESS_TOKEN_PROPERTY + "=" + escapePropertyValue(tokenPair.getAccessToken()) + "\n"
				+ REFRESH_TOKEN_PROPERTY + "=" + escapePropertyValue(tokenPair.getRefreshToken()) + "\n";
			ByteBuffer buffer = StandardCharsets.UTF_8.encode(content);
			try (FileChannel channel = FileChannel.open(
				temporaryFile,
				StandardOpenOption.WRITE,
				StandardOpenOption.TRUNCATE_EXISTING))
			{
				while (buffer.hasRemaining())
				{
					channel.write(buffer);
				}
				channel.force(true);
			}

			try
			{
				Files.move(
					temporaryFile,
					credentialsFile,
					StandardCopyOption.ATOMIC_MOVE,
					StandardCopyOption.REPLACE_EXISTING);
			}
			catch (AtomicMoveNotSupportedException ex)
			{
				throw new SanitizedIOException("OAuth credential persistence failed (category: atomic_move_unsupported)");
			}
		}
		catch (SanitizedIOException ex)
		{
			throw ex;
		}
		catch (IOException | RuntimeException ex)
		{
			throw new SanitizedIOException("OAuth credential persistence failed (category: filesystem)");
		}
		finally
		{
			try
			{
				Files.deleteIfExists(temporaryFile);
			}
			catch (IOException ignored)
			{
				// The target file was already moved or startup is failing with a sanitized error.
			}
		}
	}

	private Future<RefreshAccessTokenResponse> requestRefresh(
		String method,
		java.net.URL url,
		java.util.Map<String, String> headers,
		String body)
	{
		if (closed)
		{
			return CompletableFuture.completedFuture(TokenResponse.failure());
		}
		if (bypassInitialClientRefresh.compareAndSet(true, false))
		{
			return CompletableFuture.completedFuture(TokenResponse.success(currentTokenPair));
		}
		return CompletableFuture.supplyAsync(this::refreshForClient, refreshExecutor);
	}

	private synchronized RefreshAccessTokenResponse refreshForClient()
	{
		if (closed)
		{
			return TokenResponse.failure();
		}

		JagexOAuthClient.TokenRefreshResult result = oauthClient.refreshTokens(
			currentTokenPair.getRefreshToken());
		if (!result.isSuccess())
		{
			logFailure(
				"runtime",
				"refresh_token",
				result.getFailureCategory(),
				result.getHttpStatus(),
				result.getErrorCode());
			return TokenResponse.failure();
		}

		JagexOAuthClient.TokenPair refreshed = result.getTokenPair();
		try
		{
			writeCredentialsAtomically(credentialsFile, refreshed);
		}
		catch (IOException ex)
		{
			log.warn("OAuth credential attempt failed (source: runtime, method: persist, category: filesystem)");
			return TokenResponse.failure();
		}
		currentTokenPair = refreshed;
		log.info("OAuth credentials refreshed (source: runtime)");
		return TokenResponse.success(refreshed);
	}

	private static void logFailure(
		String source,
		String method,
		@Nullable JagexOAuthClient.FailureCategory failureCategory,
		int httpStatus,
		@Nullable String errorCode)
	{
		String category = failureCategory == null
			? "unknown"
			: failureCategory.name().toLowerCase(Locale.ROOT);
		log.warn(
			"OAuth credential attempt failed (source: {}, method: {}, category: {}, http_status: {}, oauth_error: {})",
			source,
			method,
			category,
			httpStatus == 0 ? "none" : Integer.toString(httpStatus),
			errorCode == null ? "none" : errorCode);
	}

	private static String formatAuthenticationFailure(JagexOAuthClient.TokenRefreshResult result)
	{
		JagexOAuthClient.FailureCategory failureCategory = result.getFailureCategory();
		String category = failureCategory == null
			? "unknown"
			: failureCategory.name().toLowerCase(Locale.ROOT);
		String status = result.getHttpStatus() == 0
			? "none"
			: Integer.toString(result.getHttpStatus());
		String errorCode = result.getErrorCode() == null ? "none" : result.getErrorCode();
		return "OAuth authentication failed (category: " + category
			+ ", http_status: " + status
			+ ", oauth_error: " + errorCode + ")";
	}

	private static void validateCharacterId(@Nullable String characterId)
	{
		if (characterId == null || characterId.isEmpty())
		{
			throw new IllegalArgumentException("OAuth login requires --character-id");
		}
		for (int i = 0; i < characterId.length(); i++)
		{
			if (!Character.isDigit(characterId.charAt(i)))
			{
				throw new IllegalArgumentException("--character-id must be numeric for OAuth login");
			}
		}
	}

	private static void validateToken(@Nullable String token, String optionName)
	{
		if (!isTokenValid(token))
		{
			throw new IllegalArgumentException(optionName + " must contain a non-empty token");
		}
	}

	private static boolean isTokenValid(@Nullable String token)
	{
		if (token == null || token.isEmpty() || !token.equals(token.trim()))
		{
			return false;
		}
		for (int i = 0; i < token.length(); i++)
		{
			if (Character.isISOControl(token.charAt(i)))
			{
				return false;
			}
		}
		return true;
	}

	private static String escapePropertyValue(String value)
	{
		return value.replace("\\", "\\\\");
	}

	private static void setOwnerOnlyPermissions(Path path, boolean directory) throws IOException
	{
		try
		{
			EnumSet<PosixFilePermission> permissions = EnumSet.of(
				PosixFilePermission.OWNER_READ,
				PosixFilePermission.OWNER_WRITE);
			if (directory)
			{
				permissions.add(PosixFilePermission.OWNER_EXECUTE);
			}
			Files.setPosixFilePermissions(path, permissions);
		}
		catch (UnsupportedOperationException ignored)
		{
			// Windows entries inherit the current user's ACL from ~/.runelite.
		}
	}

	private static void restoreCredentialsPath(
		boolean credentialsPathInstalled,
		@Nullable String previousCredentialsPath,
		Path credentialsFile)
	{
		if (!credentialsPathInstalled)
		{
			return;
		}
		String installedPath = credentialsFile.getParent().getFileName()
			+ java.io.File.separator
			+ credentialsFile.getFileName();
		if (!installedPath.equals(System.getProperty(CREDENTIALS_PATH_PROPERTY)))
		{
			return;
		}
		if (previousCredentialsPath == null)
		{
			System.clearProperty(CREDENTIALS_PATH_PROPERTY);
		}
		else
		{
			System.setProperty(CREDENTIALS_PATH_PROPERTY, previousCredentialsPath);
		}
	}

	private static void closeLock(@Nullable FileLock fileLock, @Nullable FileChannel lockChannel)
	{
		try
		{
			if (fileLock != null)
			{
				fileLock.release();
			}
		}
		catch (IOException ignored)
		{
		}
		try
		{
			if (lockChannel != null)
			{
				lockChannel.close();
			}
		}
		catch (IOException ignored)
		{
		}
	}

	public RefreshAccessTokenRequester getRefreshTokenRequester()
	{
		return refreshTokenRequester;
	}

	Path getCredentialsFile()
	{
		return credentialsFile;
	}

	@Override
	public synchronized void close()
	{
		if (closed)
		{
			return;
		}
		closed = true;
		refreshExecutor.shutdownNow();
		restoreCredentialsPath(true, previousCredentialsPath, credentialsFile);
		closeLock(fileLock, lockChannel);
	}

	private static final class LoadedCredentials
	{
		private final JagexOAuthClient.TokenPair tokenPair;
		private final boolean normalized;

		private LoadedCredentials(JagexOAuthClient.TokenPair tokenPair, boolean normalized)
		{
			this.tokenPair = tokenPair;
			this.normalized = normalized;
		}
	}

	private static final class TokenResponse implements RefreshAccessTokenResponse
	{
		private static final TokenResponse FAILURE = new TokenResponse(null);

		private final JagexOAuthClient.TokenPair tokenPair;

		private TokenResponse(@Nullable JagexOAuthClient.TokenPair tokenPair)
		{
			this.tokenPair = tokenPair;
		}

		private static TokenResponse success(JagexOAuthClient.TokenPair tokenPair)
		{
			return new TokenResponse(tokenPair);
		}

		private static TokenResponse failure()
		{
			return FAILURE;
		}

		@Override
		public boolean isSuccess()
		{
			return tokenPair != null;
		}

		@Override
		public String getAccessToken()
		{
			return tokenPair == null ? "" : tokenPair.getAccessToken();
		}

		@Override
		public String getRefreshToken()
		{
			return tokenPair == null ? "" : tokenPair.getRefreshToken();
		}
	}

	private static final class SanitizedIOException extends IOException
	{
		private SanitizedIOException(String message)
		{
			super(message);
		}
	}
}
