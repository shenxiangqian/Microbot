/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExternalScriptIdentityTest
{
	private static final String SCRIPT_CLASS = "example.ExternalScript";

	@Test
	public void matchesReloadedClassFromSameArtifact()
	{
		ExternalScriptIdentity identity = identity();
		assertTrue(identity.matches(
			"example-artifact",
			Paths.get("other.jar"),
			Arrays.asList(SCRIPT_CLASS, "example.SecondScript")));
	}

	@Test
	public void rejectsArtifactWhenScriptClassWasRemoved()
	{
		ExternalScriptIdentity identity = identity();
		assertFalse(identity.matches(
			"example-artifact",
			Paths.get("external-scripts.jar"),
			Collections.singletonList("example.SecondScript")));
	}

	private static ExternalScriptIdentity identity()
	{
		return ExternalScriptIdentity.of(
			"example-artifact",
			SCRIPT_CLASS,
			Paths.get("external-scripts.jar"),
			"External Script");
	}
}
