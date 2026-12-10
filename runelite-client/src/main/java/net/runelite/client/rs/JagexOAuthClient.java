/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package net.runelite.client.rs;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.annotation.Nullable;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class JagexOAuthClient
{
	private static final HttpUrl DEFAULT_AUTH_BASE_URL = HttpUrl.get("https://auth.jagex.com/");
	private static final String PLAY_PATH = "public/v1/games/YCfdbvr2pM1zUYMxJRexZY/play";
	private static final String REFRESH_PATH = "shield/oauth/token";
	private static final String REFRESH_SCOPE = "gamesso.token.create";
	private static final String CLIENT_CREDENTIALS = Base64.getEncoder().encodeToString(
		"com_jagex_auth_desktop_runelite:public".getBytes(StandardCharsets.US_ASCII));

	private final OkHttpClient httpClient;
	private final HttpUrl authBaseUrl;
	private final Gson gson = new Gson();

	JagexOAuthClient(OkHttpClient httpClient)
	{
		this(httpClient, DEFAULT_AUTH_BASE_URL);
	}

	JagexOAuthClient(OkHttpClient httpClient, HttpUrl authBaseUrl)
	{
		this.httpClient = httpClient;
		this.authBaseUrl = authBaseUrl;
	}

	AccessTokenResult validateAccessToken(String accessToken)
	{
		HttpUrl url = authBaseUrl.resolve(PLAY_PATH);
		if (url == null)
		{
			return AccessTokenResult.failure(FailureCategory.PROTOCOL);
		}

		Request request = new Request.Builder()
			.url(url)
			.header("Accept", "application/json")
			.header("Authorization", "Bearer " + accessToken)
			.get()
			.build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful())
			{
				return AccessTokenResult.failure(
					classifyStatus(response.code()),
					response.code(),
					readErrorCode(response.body()));
			}

			JsonObject json = readJson(response.body());
			if (json == null || !hasNonEmptyString(json, "token"))
			{
				return AccessTokenResult.failure(FailureCategory.PROTOCOL);
			}
			return AccessTokenResult.valid();
		}
		catch (IOException ex)
		{
			return AccessTokenResult.failure(FailureCategory.NETWORK);
		}
	}

	TokenRefreshResult refreshTokens(String refreshToken)
	{
		HttpUrl refreshEndpoint = authBaseUrl.resolve(REFRESH_PATH);
		if (refreshEndpoint == null)
		{
			return TokenRefreshResult.failure(FailureCategory.PROTOCOL);
		}

		HttpUrl url = refreshEndpoint.newBuilder()
			.addQueryParameter("grant_type", "refresh_token")
			.addQueryParameter("scope", REFRESH_SCOPE)
			.addQueryParameter("refresh_token", refreshToken)
			.build();
		Request request = new Request.Builder()
			.url(url)
			.header("Accept", "application/json")
			.header("Authorization", "Basic " + CLIENT_CREDENTIALS)
			.post(RequestBody.create(null, new byte[0]))
			.build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful())
			{
				return TokenRefreshResult.failure(
					classifyStatus(response.code()),
					response.code(),
					readErrorCode(response.body()));
			}

			JsonObject json = readJson(response.body());
			if (json == null
				|| !hasNonEmptyString(json, "access_token")
				|| !hasNonEmptyString(json, "refresh_token"))
			{
				return TokenRefreshResult.failure(FailureCategory.PROTOCOL);
			}

			return TokenRefreshResult.success(new TokenPair(
				json.get("access_token").getAsString(),
				json.get("refresh_token").getAsString()));
		}
		catch (IOException ex)
		{
			return TokenRefreshResult.failure(FailureCategory.NETWORK);
		}
	}

	@Nullable
	private JsonObject readJson(@Nullable ResponseBody responseBody) throws IOException
	{
		if (responseBody == null)
		{
			return null;
		}

		try
		{
			return gson.fromJson(responseBody.string(), JsonObject.class);
		}
		catch (JsonParseException | IllegalStateException ex)
		{
			return null;
		}
	}

	@Nullable
	private String readErrorCode(@Nullable ResponseBody responseBody)
	{
		try
		{
			JsonObject json = readJson(responseBody);
			if (json == null || !hasNonEmptyString(json, "error"))
			{
				return null;
			}

			String errorCode = json.get("error").getAsString();
			if (errorCode.length() > 64)
			{
				return null;
			}
			for (int i = 0; i < errorCode.length(); i++)
			{
				char c = errorCode.charAt(i);
				if (!Character.isLetterOrDigit(c) && c != '_' && c != '-' && c != '.')
				{
					return null;
				}
			}
			return errorCode;
		}
		catch (IOException ex)
		{
			return null;
		}
	}

	private static boolean hasNonEmptyString(JsonObject json, String property)
	{
		return json.has(property)
			&& json.get(property).isJsonPrimitive()
			&& !json.get(property).getAsString().isEmpty();
	}

	private static FailureCategory classifyStatus(int statusCode)
	{
		if (statusCode == 429)
		{
			return FailureCategory.RATE_LIMITED;
		}
		if (statusCode >= 500)
		{
			return FailureCategory.SERVER;
		}
		return FailureCategory.INVALID_CREDENTIALS;
	}

	enum FailureCategory
	{
		INVALID_CREDENTIALS,
		NETWORK,
		PROTOCOL,
		RATE_LIMITED,
		SERVER
	}

	static final class TokenPair
	{
		private final String accessToken;
		private final String refreshToken;

		TokenPair(String accessToken, String refreshToken)
		{
			this.accessToken = accessToken;
			this.refreshToken = refreshToken;
		}

		String getAccessToken()
		{
			return accessToken;
		}

		String getRefreshToken()
		{
			return refreshToken;
		}
	}

	static final class AccessTokenResult
	{
		private final boolean valid;
		private final FailureCategory failureCategory;
		private final int httpStatus;
		private final String errorCode;

		private AccessTokenResult(
			boolean valid,
			@Nullable FailureCategory failureCategory,
			int httpStatus,
			@Nullable String errorCode)
		{
			this.valid = valid;
			this.failureCategory = failureCategory;
			this.httpStatus = httpStatus;
			this.errorCode = errorCode;
		}

		static AccessTokenResult valid()
		{
			return new AccessTokenResult(true, null, 0, null);
		}

		static AccessTokenResult failure(FailureCategory failureCategory)
		{
			return failure(failureCategory, 0, null);
		}

		static AccessTokenResult failure(
			FailureCategory failureCategory,
			int httpStatus,
			@Nullable String errorCode)
		{
			return new AccessTokenResult(false, failureCategory, httpStatus, errorCode);
		}

		boolean isValid()
		{
			return valid;
		}

		@Nullable
		FailureCategory getFailureCategory()
		{
			return failureCategory;
		}

		int getHttpStatus()
		{
			return httpStatus;
		}

		@Nullable
		String getErrorCode()
		{
			return errorCode;
		}
	}

	static final class TokenRefreshResult
	{
		private final TokenPair tokenPair;
		private final FailureCategory failureCategory;
		private final int httpStatus;
		private final String errorCode;

		private TokenRefreshResult(
			@Nullable TokenPair tokenPair,
			@Nullable FailureCategory failureCategory,
			int httpStatus,
			@Nullable String errorCode)
		{
			this.tokenPair = tokenPair;
			this.failureCategory = failureCategory;
			this.httpStatus = httpStatus;
			this.errorCode = errorCode;
		}

		static TokenRefreshResult success(TokenPair tokenPair)
		{
			return new TokenRefreshResult(tokenPair, null, 0, null);
		}

		static TokenRefreshResult failure(FailureCategory failureCategory)
		{
			return failure(failureCategory, 0, null);
		}

		static TokenRefreshResult failure(
			FailureCategory failureCategory,
			int httpStatus,
			@Nullable String errorCode)
		{
			return new TokenRefreshResult(null, failureCategory, httpStatus, errorCode);
		}

		boolean isSuccess()
		{
			return tokenPair != null;
		}

		@Nullable
		TokenPair getTokenPair()
		{
			return tokenPair;
		}

		@Nullable
		FailureCategory getFailureCategory()
		{
			return failureCategory;
		}

		int getHttpStatus()
		{
			return httpStatus;
		}

		@Nullable
		String getErrorCode()
		{
			return errorCode;
		}
	}
}
