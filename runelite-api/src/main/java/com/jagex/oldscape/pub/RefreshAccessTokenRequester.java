/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package com.jagex.oldscape.pub;

import java.net.URL;
import java.util.Map;
import java.util.concurrent.Future;

public interface RefreshAccessTokenRequester
{
	Future<RefreshAccessTokenResponse> request(String method, URL url, Map<String, String> headers, String body);
}
