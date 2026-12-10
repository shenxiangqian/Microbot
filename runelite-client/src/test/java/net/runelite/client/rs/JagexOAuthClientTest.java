/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package net.runelite.client.rs;

import java.util.concurrent.TimeUnit;
import okhttp3.Credentials;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Rule;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class JagexOAuthClientTest
{
	@Rule
	public final MockWebServer server = new MockWebServer();

	private final OkHttpClient httpClient = new OkHttpClient();

	@Test
	public void testValidatesAccessTokenAgainstPlayEndpoint() throws Exception
	{
		server.enqueue(new MockResponse()
			.setResponseCode(200)
			.setBody("{\"token\":\"one-time-login-token\"}"));
		JagexOAuthClient client = new JagexOAuthClient(httpClient, server.url("/"));

		JagexOAuthClient.AccessTokenResult result = client.validateAccessToken("access-value");

		assertTrue(result.isValid());
		RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
		assertNotNull(request);
		assertEquals("GET", request.getMethod());
		assertEquals(
			"/public/v1/games/YCfdbvr2pM1zUYMxJRexZY/play",
			request.getRequestUrl().encodedPath());
		assertEquals("Bearer access-value", request.getHeader("Authorization"));
	}

	@Test
	public void testRefreshesAndReturnsRotatedTokens() throws Exception
	{
		server.enqueue(new MockResponse()
			.setResponseCode(200)
			.setBody("{\"access_token\":\"new-access\",\"refresh_token\":\"new-refresh\"}"));
		JagexOAuthClient client = new JagexOAuthClient(httpClient, server.url("/"));

		JagexOAuthClient.TokenRefreshResult result = client.refreshTokens("old-refresh");

		assertTrue(result.isSuccess());
		assertEquals("new-access", result.getTokenPair().getAccessToken());
		assertEquals("new-refresh", result.getTokenPair().getRefreshToken());
		RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
		assertNotNull(request);
		assertEquals("POST", request.getMethod());
		assertEquals("/shield/oauth/token", request.getRequestUrl().encodedPath());
		assertEquals("refresh_token", request.getRequestUrl().queryParameter("grant_type"));
		assertEquals("gamesso.token.create", request.getRequestUrl().queryParameter("scope"));
		assertEquals("old-refresh", request.getRequestUrl().queryParameter("refresh_token"));
		assertEquals(
			Credentials.basic("com_jagex_auth_desktop_runelite", "public"),
			request.getHeader("Authorization"));
	}

	@Test
	public void testRejectsMalformedSuccessfulResponse()
	{
		server.enqueue(new MockResponse().setResponseCode(200).setBody("{}"));
		JagexOAuthClient client = new JagexOAuthClient(httpClient, server.url("/"));

		JagexOAuthClient.AccessTokenResult result = client.validateAccessToken("access-value");

		assertFalse(result.isValid());
		assertEquals(JagexOAuthClient.FailureCategory.PROTOCOL, result.getFailureCategory());
	}

	@Test
	public void testClassifiesRejectedToken()
	{
		server.enqueue(new MockResponse()
			.setResponseCode(401)
			.setBody("{\"error\":\"invalid_token\",\"error_description\":\"do not log this\"}"));
		JagexOAuthClient client = new JagexOAuthClient(httpClient, server.url("/"));

		JagexOAuthClient.AccessTokenResult result = client.validateAccessToken("access-value");

		assertFalse(result.isValid());
		assertEquals(JagexOAuthClient.FailureCategory.INVALID_CREDENTIALS, result.getFailureCategory());
		assertEquals(401, result.getHttpStatus());
		assertEquals("invalid_token", result.getErrorCode());
	}

	@Test
	public void testCapturesSafeRefreshErrorCode()
	{
		server.enqueue(new MockResponse()
			.setResponseCode(400)
			.setBody("{\"error\":\"invalid_grant\",\"error_description\":\"do not log this\"}"));
		JagexOAuthClient client = new JagexOAuthClient(httpClient, server.url("/"));

		JagexOAuthClient.TokenRefreshResult result = client.refreshTokens("refresh-value");

		assertFalse(result.isSuccess());
		assertEquals(JagexOAuthClient.FailureCategory.INVALID_CREDENTIALS, result.getFailureCategory());
		assertEquals(400, result.getHttpStatus());
		assertEquals("invalid_grant", result.getErrorCode());
	}
}
