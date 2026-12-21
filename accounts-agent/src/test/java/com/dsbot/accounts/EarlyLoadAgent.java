package com.dsbot.accounts;

import java.lang.instrument.Instrumentation;

/** Tests the case where another earlier agent loads RuneLite before our transformer exists. */
public final class EarlyLoadAgent
{
	private EarlyLoadAgent()
	{
	}

	public static void premain(String arguments, Instrumentation instrumentation) throws ClassNotFoundException
	{
		Class.forName("net.runelite.client.RuneLite", false, ClassLoader.getSystemClassLoader());
	}
}
