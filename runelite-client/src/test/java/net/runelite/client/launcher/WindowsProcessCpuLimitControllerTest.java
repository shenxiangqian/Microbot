package net.runelite.client.launcher;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.client.launcher.WindowsProcessCpuLimitController.CpuRateInformation;
import net.runelite.client.launcher.WindowsProcessCpuLimitController.JobApi;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Native calls are mocked: these tests must never assign the test runner to a real Windows job. */
public class WindowsProcessCpuLimitControllerTest
{
	private JobApi api;
	private final HANDLE process = new HANDLE(Pointer.createConstant(-1));
	private final HANDLE job = new HANDLE(Pointer.createConstant(0x1234));
	private final AtomicInteger requestedFlags = new AtomicInteger();
	private final AtomicInteger requestedRate = new AtomicInteger();

	@Before
	public void setUp()
	{
		api = mock(JobApi.class);
		when(api.GetCurrentProcess()).thenReturn(process);
		when(api.IsProcessInJob(eq(process), isNull(), any(IntByReference.class))).thenReturn(true);
		when(api.CreateJobObjectW(isNull(), isNull())).thenReturn(job);
		when(api.CloseHandle(job)).thenReturn(true);
		when(api.AssignProcessToJobObject(job, process)).thenReturn(true);
		doAnswer(invocation ->
		{
			Pointer information = invocation.getArgument(2);
			requestedFlags.set(information.getInt(0));
			requestedRate.set(information.getInt(4));
			return true;
		}).when(api).SetInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8));
		doAnswer(invocation ->
		{
			Pointer information = invocation.getArgument(2);
			information.setInt(0, requestedFlags.get());
			information.setInt(4, requestedRate.get());
			return true;
		}).when(api).QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull());
	}

	@Test
	public void cpuRateStructureMatchesTwoFourByteWindowsFields()
	{
		CpuRateInformation information = new CpuRateInformation();
		information.controlFlags = 5;
		information.cpuRate = 2000;
		information.write();
		assertEquals(8, information.size());
		assertEquals(5, information.getPointer().getInt(0));
		assertEquals(2000, information.getPointer().getInt(4));
		assertEquals(15, WindowsProcessCpuLimitController.JOB_OBJECT_CPU_RATE_CONTROL_INFORMATION);
	}

	@Test
	public void configuresAndVerifiesAnAnonymousHardCapBeforeAssigningOnlyTheCurrentProcess()
	{
		WindowsProcessCpuLimitController controller = WindowsProcessCpuLimitController.start(20, api);
		assertEquals(20, controller.getPercent());
		assertFalse(controller.wasAlreadyInJob());
		assertEquals(5, requestedFlags.get());
		assertEquals(2000, requestedRate.get());
		InOrder ordered = inOrder(api);
		ordered.verify(api).GetCurrentProcess();
		ordered.verify(api).IsProcessInJob(eq(process), isNull(), any(IntByReference.class));
		ordered.verify(api).CreateJobObjectW(Pointer.NULL, null);
		ordered.verify(api).SetInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8));
		ordered.verify(api).QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull());
		ordered.verify(api).AssignProcessToJobObject(job, process);
		verify(api, never()).CloseHandle(any());

		controller.close();
		controller.close();
		ordered.verify(api).CloseHandle(job);
		ordered.verifyNoMoreInteractions();
		verify(api, never()).CloseHandle(process);
	}

	@Test
	public void validatesPercentBeforeTouchingTheNativeFacade()
	{
		for (int invalid : new int[]{Integer.MIN_VALUE, -1, 0, 101, Integer.MAX_VALUE})
		{
			try
			{
				WindowsProcessCpuLimitController.start(invalid, api);
				fail("Expected invalid CPU percentage to be rejected");
			}
			catch (IllegalArgumentException expected)
			{
				assertTrue(expected.getMessage().contains("1 to 100"));
			}
		}
		verifyNoInteractions(api);
	}

	@Test
	public void acceptsBothPercentageBoundariesWithoutChangingTheirMeaning()
	{
		try (WindowsProcessCpuLimitController minimum = WindowsProcessCpuLimitController.start(1, api))
		{
			assertEquals(1, minimum.getPercent());
			assertEquals(100, requestedRate.get());
		}
		try (WindowsProcessCpuLimitController maximum = WindowsProcessCpuLimitController.start(100, api))
		{
			assertEquals(100, maximum.getPercent());
			assertEquals(10000, requestedRate.get());
		}
	}

	@Test
	public void existingJobMembershipIsReportedWithoutPretendingToKnowItsAncestors()
	{
		doAnswer(invocation ->
		{
			((IntByReference) invocation.getArgument(2)).setValue(1);
			return true;
		}).when(api).IsProcessInJob(eq(process), isNull(), any(IntByReference.class));
		try (WindowsProcessCpuLimitController controller = WindowsProcessCpuLimitController.start(20, api))
		{
			assertTrue(controller.wasAlreadyInJob());
			assertEquals(2000, requestedRate.get());
			verify(api).AssignProcessToJobObject(job, process);
			verify(api).QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull());
		}
	}

	@Test
	public void everyLaunchCreatesItsOwnUnnamedJob()
	{
		HANDLE secondJob = new HANDLE(Pointer.createConstant(0x5678));
		when(api.CreateJobObjectW(isNull(), isNull())).thenReturn(job, secondJob);
		when(api.SetInformationJobObject(eq(secondJob), eq(15), any(Pointer.class), eq(8))).thenReturn(true);
		doAnswer(invocation ->
		{
			Pointer information = invocation.getArgument(2);
			information.setInt(0, 5);
			information.setInt(4, 3000);
			return true;
		}).when(api).QueryInformationJobObject(eq(secondJob), eq(15), any(Pointer.class), eq(8), isNull());
		when(api.AssignProcessToJobObject(secondJob, process)).thenReturn(true);
		when(api.CloseHandle(secondJob)).thenReturn(true);
		try (WindowsProcessCpuLimitController first = WindowsProcessCpuLimitController.start(20, api);
			WindowsProcessCpuLimitController second = WindowsProcessCpuLimitController.start(30, api))
		{
			assertEquals(20, first.getPercent());
			assertEquals(30, second.getPercent());
			verify(api, times(2)).CreateJobObjectW(Pointer.NULL, null);
			verify(api).AssignProcessToJobObject(job, process);
			verify(api).AssignProcessToJobObject(secondJob, process);
		}
		verify(api).CloseHandle(job);
		verify(api).CloseHandle(secondJob);
		verify(api, never()).CloseHandle(process);
	}

	@Test
	public void membershipFailureDoesNotCreateOrCloseAJob()
	{
		when(api.IsProcessInJob(eq(process), isNull(), any(IntByReference.class))).thenReturn(false);
		when(api.GetLastError()).thenReturn(5);
		IllegalStateException failure = startFailure();
		assertTrue(failure.getMessage().contains("IsProcessInJob"));
		assertTrue(failure.getMessage().contains("Windows error 5"));
		verify(api, never()).CreateJobObjectW(any(), any());
		verify(api, never()).CloseHandle(any());
	}

	@Test
	public void creationFailureDoesNotCloseTheCurrentProcessPseudoHandle()
	{
		when(api.CreateJobObjectW(isNull(), isNull())).thenReturn(null);
		when(api.GetLastError()).thenReturn(8);
		IllegalStateException failure = startFailure();
		assertTrue(failure.getMessage().contains("CreateJobObjectW"));
		assertTrue(failure.getMessage().contains("Windows error 8"));
		verify(api, never()).CloseHandle(any());
		verify(api, never()).AssignProcessToJobObject(any(), any());
	}

	@Test
	public void setFailureClosesTheOwnedJobAndRetainsTheOriginalErrorBeforeCleanup()
	{
		when(api.SetInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8))).thenReturn(false);
		when(api.GetLastError()).thenReturn(50);
		doAnswer(invocation ->
		{
			when(api.GetLastError()).thenReturn(999);
			return true;
		}).when(api).CloseHandle(job);
		IllegalStateException failure = startFailure();
		assertTrue(failure.getMessage().contains("SetInformationJobObject"));
		assertTrue(failure.getMessage().contains("Windows error 50"));
		verify(api).CloseHandle(job);
		verify(api, never()).QueryInformationJobObject(any(), eq(15), any(), eq(8), any());
		verify(api, never()).AssignProcessToJobObject(any(), any());
		verify(api, never()).CloseHandle(process);
	}

	@Test
	public void queryFailureClosesTheJobBeforeAnyIrreversibleAssignment()
	{
		when(api.QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull())).thenReturn(false);
		when(api.GetLastError()).thenReturn(87);
		IllegalStateException failure = startFailure();
		assertTrue(failure.getMessage().contains("QueryInformationJobObject"));
		verify(api).CloseHandle(job);
		verify(api, never()).AssignProcessToJobObject(any(), any());
	}

	@Test
	public void mismatchedFlagsOrRateCannotBeAssigned()
	{
		for (int[] invalid : new int[][]{{1, 2000}, {5, 1000}, {7, 2000}})
		{
			doAnswer(invocation ->
			{
				Pointer information = invocation.getArgument(2);
				information.setInt(0, invalid[0]);
				information.setInt(4, invalid[1]);
				return true;
			}).when(api).QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull());
			assertTrue(startFailure().getMessage().contains("did not retain"));
		}
		verify(api, times(3)).CloseHandle(job);
		verify(api, never()).AssignProcessToJobObject(any(), any());
	}

	@Test
	public void assignmentFailurePreservesTheMainErrorIfClosingAlsoFails()
	{
		when(api.AssignProcessToJobObject(job, process)).thenReturn(false);
		when(api.CloseHandle(job)).thenReturn(false);
		when(api.GetLastError()).thenReturn(5, 6);
		IllegalStateException failure = startFailure();
		assertTrue(failure.getMessage().contains("AssignProcessToJobObject"));
		assertTrue(failure.getMessage().contains("Windows error 5"));
		assertEquals(1, failure.getSuppressed().length);
		assertTrue(failure.getSuppressed()[0].getMessage().contains("CloseHandle"));
		assertTrue(failure.getSuppressed()[0].getMessage().contains("Windows error 6"));
		verify(api, never()).CloseHandle(process);
	}

	@Test
	public void nativeLinkageFailureAlsoClosesTheOwnedJobWithoutReplacingTheCause()
	{
		UnsatisfiedLinkError missingFunction = new UnsatisfiedLinkError("synthetic native function unavailable");
		when(api.QueryInformationJobObject(eq(job), eq(15), any(Pointer.class), eq(8), isNull()))
			.thenThrow(missingFunction);
		try
		{
			WindowsProcessCpuLimitController.start(20, api);
			fail("Expected missing native function to abort startup");
		}
		catch (UnsatisfiedLinkError failure)
		{
			assertSame(missingFunction, failure);
		}
		verify(api).CloseHandle(job);
		verify(api, never()).AssignProcessToJobObject(any(), any());
	}

	@Test
	public void closeReleasesOnlyTheOwnedHandleEvenWhenItFails()
	{
		WindowsProcessCpuLimitController controller = WindowsProcessCpuLimitController.start(20, api);
		when(api.CloseHandle(job)).thenReturn(false);
		when(api.GetLastError()).thenReturn(6);
		try
		{
			controller.close();
			fail("Expected handle cleanup failure");
		}
		catch (IllegalStateException failure)
		{
			assertTrue(failure.getMessage().contains("CloseHandle"));
		}
		controller.close();
		verify(api).CloseHandle(job);
		verify(api, never()).CloseHandle(process);
	}

	private IllegalStateException startFailure()
	{
		try
		{
			WindowsProcessCpuLimitController.start(20, api);
			fail("Expected native CPU policy setup to fail");
			throw new AssertionError();
		}
		catch (IllegalStateException failure)
		{
			return failure;
		}
	}
}
