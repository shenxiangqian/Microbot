package net.runelite.client.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class CpuLimitLaunchControlTest
{
	@Test
	public void absentArgumentNeverInitializesNativeCodeOrRegistersAHook()
	{
		CpuLimitLaunchControl.Installation installation = new CpuLimitLaunchControl.Installation(
			percent -> { throw new AssertionError("Native CPU code must not be loaded"); },
			hook -> { throw new AssertionError("No shutdown hook is needed"); });
		installation.apply(CpuLimitLaunchArguments.parse(new String[0]));
	}

	@Test
	public void installsOnceAndKeepsTheJobOpenUntilShutdown()
	{
		WindowsProcessCpuLimitController controller = mock(WindowsProcessCpuLimitController.class);
		when(controller.getPercent()).thenReturn(20);
		List<Thread> hooks = new ArrayList<>();
		AtomicInteger starts = new AtomicInteger();
		IntFunction<WindowsProcessCpuLimitController> starter = percent ->
		{
			assertEquals(20, percent);
			starts.incrementAndGet();
			return controller;
		};
		CpuLimitLaunchControl.Installation installation = new CpuLimitLaunchControl.Installation(starter, hooks::add);
		installation.apply(arguments(20));
		installation.apply(arguments(20));
		installation.apply(CpuLimitLaunchArguments.parse(new String[0]));

		assertEquals(1, starts.get());
		assertEquals(1, hooks.size());
		verify(controller, never()).close();
		hooks.get(0).run();
		verify(controller).close();
	}

	@Test
	public void rejectsChangingTheQuotaInsideAnAlreadyLimitedJvm()
	{
		WindowsProcessCpuLimitController controller = mock(WindowsProcessCpuLimitController.class);
		when(controller.getPercent()).thenReturn(20);
		CpuLimitLaunchControl.Installation installation = new CpuLimitLaunchControl.Installation(
			percent -> controller, hook -> { });
		installation.apply(arguments(20));
		try
		{
			installation.apply(arguments(10));
			fail("Changing the quota requires a new process");
		}
		catch (IllegalStateException expected)
		{
			verify(controller, never()).close();
		}
	}

	@Test
	public void failedNativeSetupIsPropagatedWithoutRegisteringAHook()
	{
		RuntimeException failure = new IllegalStateException("Synthetic Windows error");
		List<Thread> hooks = new ArrayList<>();
		CpuLimitLaunchControl.Installation installation = new CpuLimitLaunchControl.Installation(
			percent -> { throw failure; }, hooks::add);
		try
		{
			installation.apply(arguments(20));
			fail("Native setup failure must stop startup");
		}
		catch (IllegalStateException expected)
		{
			assertSame(failure, expected);
			assertEquals(0, hooks.size());
		}
	}

	@Test
	public void hookFailureReleasesTheOwnedHandleAndPreservesBothErrors()
	{
		WindowsProcessCpuLimitController controller = mock(WindowsProcessCpuLimitController.class);
		when(controller.getPercent()).thenReturn(20);
		RuntimeException hookFailure = new SecurityException("Synthetic hook rejection");
		RuntimeException closeFailure = new IllegalStateException("Synthetic close failure");
		doThrow(closeFailure).when(controller).close();
		CpuLimitLaunchControl.Installation installation = new CpuLimitLaunchControl.Installation(
			percent -> controller, hook -> { throw hookFailure; });
		try
		{
			installation.apply(arguments(20));
			fail("Hook failure must stop startup");
		}
		catch (IllegalStateException expected)
		{
			assertSame(hookFailure, expected.getCause());
			assertSame(closeFailure, hookFailure.getSuppressed()[0]);
			verify(controller).close();
		}
	}

	private static CpuLimitLaunchArguments arguments(int percent)
	{
		return CpuLimitLaunchArguments.parse(new String[]{"--cpu-limit", Integer.toString(percent)});
	}
}
