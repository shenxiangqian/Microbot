/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package com.jagex.oldscape.pub;

public interface RefreshAccessTokenResponse
{
	boolean isSuccess();

	String getAccessToken();

	String getRefreshToken();
}
