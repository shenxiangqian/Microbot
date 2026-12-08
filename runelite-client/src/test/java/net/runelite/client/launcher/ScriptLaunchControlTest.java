package net.runelite.client.launcher;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ScriptLaunchControlTest
{
	@After
	public void clearRequest()
	{
		ScriptLaunchControl.consumeRequestedScript();
	}

	@Test
	public void carriesRequestOnlyOnce()
	{
		ScriptLaunchControl.apply(ScriptLaunchArguments.parse(
			new String[]{"--script", "InternalScript"}));

		assertEquals(
			"InternalScript",
			ScriptLaunchControl.consumeRequestedScript());
		assertNull(ScriptLaunchControl.consumeRequestedScript());
	}

	@Test
	public void clearsRequestWhenArgumentIsAbsent()
	{
		ScriptLaunchControl.apply(ScriptLaunchArguments.parse(
			new String[]{"--script", "InternalScript"}));
		ScriptLaunchControl.apply(ScriptLaunchArguments.parse(new String[0]));

		assertNull(ScriptLaunchControl.consumeRequestedScript());
	}
}
