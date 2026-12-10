/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package net.runelite.client.rs;

import com.jagex.oldscape.pub.RefreshAccessTokenResponse;
import java.io.IOException;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JagexOAuthCredentialsTest
{
	private static final String CHARACTER_ID = "344492934";

	@Rule
	public final MockWebServer server = new MockWebServer();

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();

	private String originalCredentialsPath;
	private Path runeLiteDirectory;
	private JagexOAuthClient oauthClient;

	@Before
	public void setUp() throws Exception
	{
		originalCredentialsPath = System.getProperty(JagexOAuthCredentials.CREDENTIALS_PATH_PROPERTY);
		runeLiteDirectory = temporaryFolder.newFolder("runelite").toPath();
		oauthClient = new JagexOAuthClient(new OkHttpClient(), server.url("/"));
	}

	@After
	public void tearDown()
	{
		if (originalCredentialsPath == null)
		{
			System.clearProperty(JagexOAuthCredentials.CREDENTIALS_PATH_PROPERTY);
		}
		else
		{
			System.setProperty(JagexOAuthCredentials.CREDENTIALS_PATH_PROPERTY, originalCredentialsPath);
		}
	}

	@Test
	public void testPrefersValidLocalAccessTokenAndBypassesInitialClientRefresh() throws Exception
	{
		Path credentialsFile = writeLocalCredentials("local-access", "local-refresh");
		enqueueAccessSuccess();

		try (JagexOAuthCredentials credentials = install("cli-access", "cli-refresh"))
		{
			assertEquals(
				Paths.get(JagexOAuthCredentials.CREDENTIALS_DIRECTORY, CHARACTER_ID + ".properties").toString(),
				System.getProperty(JagexOAuthCredentials.CREDENTIALS_PATH_PROPERTY));
			assertCredentials(credentialsFile, "local-access", "local-refresh");

			RefreshAccessTokenResponse response = credentials.getRefreshTokenRequester()
				.request("POST", new URL("https://auth.jagex.com/shield/oauth/token"), Collections.emptyMap(), "")
				.get(1, TimeUnit.SECONDS);
			assertTrue(response.isSuccess());
			assertEquals("local-access", response.getAccessToken());
			assertEquals("local-refresh", response.getRefreshToken());
			assertEquals(1, server.getRequestCount());
		}

		assertEquals(originalCredentialsPath,
			System.getProperty(JagexOAuthCredentials.CREDENTIALS_PATH_PROPERTY));
	}

	@Test
	public void testRefreshesInvalidLocalCredentials() throws Exception
	{
		Path credentialsFile = writeLocalCredentials("expired-local-access", "local-refresh");
		server.enqueue(new MockResponse().setResponseCode(401));
		enqueueRefreshSuccess("local-new-access", "local-new-refresh");

		try (JagexOAuthCredentials ignored = install("cli-access", "cli-refresh"))
		{
			assertCredentials(credentialsFile, "local-new-access", "local-new-refresh");
		}

		assertEquals("Bearer expired-local-access", takeRequest().getHeader("Authorization"));
		assertEquals("local-refresh", takeRequest().getRequestUrl().queryParameter("refresh_token"));
	}

	@Test
	public void testUsesValidCommandLineAccessWhenNoLocalFileExists() throws Exception
	{
		enqueueAccessSuccess();

		Path credentialsFile;
		try (JagexOAuthCredentials credentials = install("cli-access", "cli-refresh"))
		{
			credentialsFile = credentials.getCredentialsFile();
			assertCredentials(credentialsFile, "cli-access", "cli-refresh");
			assertEquals(
				"JX_ACCESS_TOKEN=cli-access\nJX_REFRESH_TOKEN=cli-refresh\n",
				Files.readString(credentialsFile, StandardCharsets.UTF_8));
		}

		assertTrue(Files.exists(credentialsFile));
		assertEquals("Bearer cli-access", takeRequest().getHeader("Authorization"));
	}

	@Test
	public void testFallsBackToCommandLineRefreshAfterLocalAndCommandLineAccessFail() throws Exception
	{
		Path credentialsFile = writeLocalCredentials("local-access", "local-refresh");
		server.enqueue(new MockResponse().setResponseCode(401));
		server.enqueue(new MockResponse().setResponseCode(400));
		server.enqueue(new MockResponse().setResponseCode(401));
		enqueueRefreshSuccess("cli-new-access", "cli-new-refresh");

		try (JagexOAuthCredentials ignored = install("cli-access", "cli-refresh"))
		{
			assertCredentials(credentialsFile, "cli-new-access", "cli-new-refresh");
		}

		assertEquals("Bearer local-access", takeRequest().getHeader("Authorization"));
		assertEquals("local-refresh", takeRequest().getRequestUrl().queryParameter("refresh_token"));
		assertEquals("Bearer cli-access", takeRequest().getHeader("Authorization"));
		assertEquals("cli-refresh", takeRequest().getRequestUrl().queryParameter("refresh_token"));
	}

	@Test
	public void testAllFailuresPreserveOldFile() throws Exception
	{
		Path credentialsFile = writeLocalCredentials("old-access", "old-refresh");
		byte[] originalFile = Files.readAllBytes(credentialsFile);
		server.enqueue(new MockResponse().setResponseCode(401));
		server.enqueue(new MockResponse().setResponseCode(400));
		server.enqueue(new MockResponse().setResponseCode(401));
		server.enqueue(new MockResponse().setResponseCode(400));

		try
		{
			install("cli-access", "cli-refresh");
			fail("Expected OAuth authentication failure");
		}
		catch (IOException ex)
		{
			assertFalse(ex.getMessage().contains(CHARACTER_ID));
			assertFalse(ex.getMessage().contains("access"));
			assertFalse(ex.getMessage().contains("refresh"));
		}

		assertArrayEquals(originalFile, Files.readAllBytes(credentialsFile));
	}

	@Test
	public void testRejectsSecondProcessLockForSameCharacter() throws Exception
	{
		writeLocalCredentials("local-access", "local-refresh");
		enqueueAccessSuccess();

		try (JagexOAuthCredentials ignored = install("cli-access", "cli-refresh"))
		{
			try
			{
				install("second-access", "second-refresh");
				fail("Expected the second character lock to fail");
			}
			catch (IOException ex)
			{
				assertEquals("OAuth credential lock is already held", ex.getMessage());
			}
		}
	}

	@Test
	public void testRuntimeRefreshPersistsRotatedTokensBeforeReturning() throws Exception
	{
		Path credentialsFile = writeLocalCredentials("local-access", "local-refresh");
		enqueueAccessSuccess();

		try (JagexOAuthCredentials credentials = install("cli-access", "cli-refresh"))
		{
			credentials.getRefreshTokenRequester()
				.request("POST", new URL("https://auth.jagex.com/shield/oauth/token"), Collections.emptyMap(), "")
				.get(1, TimeUnit.SECONDS);

			enqueueRefreshSuccess("runtime-access", "runtime-refresh");
			RefreshAccessTokenResponse response = credentials.getRefreshTokenRequester()
				.request("POST", new URL("https://auth.jagex.com/shield/oauth/token"), Collections.emptyMap(), "")
				.get(2, TimeUnit.SECONDS);

			assertTrue(response.isSuccess());
			assertEquals("runtime-access", response.getAccessToken());
			assertEquals("runtime-refresh", response.getRefreshToken());
			assertCredentials(credentialsFile, "runtime-access", "runtime-refresh");
		}
	}

	private JagexOAuthCredentials install(String accessToken, String refreshToken) throws IOException
	{
		return JagexOAuthCredentials.install(
			runeLiteDirectory,
			oauthClient,
			accessToken,
			refreshToken,
			CHARACTER_ID);
	}

	private Path writeLocalCredentials(String accessToken, String refreshToken) throws IOException
	{
		Path directory = runeLiteDirectory.resolve(JagexOAuthCredentials.CREDENTIALS_DIRECTORY);
		Files.createDirectories(directory);
		Path credentialsFile = directory.resolve(CHARACTER_ID + ".properties");
		Files.writeString(
			credentialsFile,
			JagexOAuthCredentials.ACCESS_TOKEN_PROPERTY + "=" + accessToken + "\n"
				+ JagexOAuthCredentials.REFRESH_TOKEN_PROPERTY + "=" + refreshToken + "\n",
			StandardCharsets.UTF_8);
		return credentialsFile;
	}

	private void assertCredentials(Path credentialsFile, String accessToken, String refreshToken) throws IOException
	{
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(credentialsFile, StandardCharsets.UTF_8))
		{
			properties.load(reader);
		}
		assertEquals(2, properties.size());
		assertEquals(accessToken, properties.getProperty(JagexOAuthCredentials.ACCESS_TOKEN_PROPERTY));
		assertEquals(refreshToken, properties.getProperty(JagexOAuthCredentials.REFRESH_TOKEN_PROPERTY));
	}

	private void enqueueAccessSuccess()
	{
		server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"token\":\"otl\"}"));
	}

	private void enqueueRefreshSuccess(String accessToken, String refreshToken)
	{
		server.enqueue(new MockResponse()
			.setResponseCode(200)
			.setBody("{\"access_token\":\"" + accessToken
				+ "\",\"refresh_token\":\"" + refreshToken + "\"}"));
	}

	private RecordedRequest takeRequest() throws InterruptedException
	{
		RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
		assertNotNull(request);
		return request;
	}

}
