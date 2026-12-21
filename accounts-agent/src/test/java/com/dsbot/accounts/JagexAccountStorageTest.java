/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package com.dsbot.accounts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JagexAccountStorageTest
{
	@Rule
	public TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void sharesAllStandardCachesAcrossCharactersAndPreservesPreferences() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path firstHome = root.resolve("123").resolve(".runelite");
		write(firstHome.resolve("random.dat"), "identity");
		write(live(firstHome).resolve("preferences.dat"), "first-preferences");
		write(live(firstHome).resolve("preferences2.dat"), "first-preferences2");
		write(live(shared).resolve("preferences.dat"), "public-preferences");

		Path first = JagexAccountStorage.prepare(shared, root, "123", false);
		Path second = JagexAccountStorage.prepare(shared, root, "456", false);
		assertEquals(firstHome, first);
		try (Stream<Path> files = Files.list(live(second)))
		{
			assertEquals(27L, files.count());
		}
		try (Stream<Path> files = Files.list(live(second)))
		{
			for (Path file : files.collect(Collectors.toList()))
			{
				assertTrue(Files.isSameFile(file, live(first).resolve(file.getFileName())));
				assertTrue(Files.isSameFile(file, live(shared).resolve(file.getFileName())));
			}
		}
		assertEquals("identity", read(first.resolve("random.dat")));
		assertEquals("first-preferences", read(live(first).resolve("preferences.dat")));
		assertEquals("first-preferences2", read(live(first).resolve("preferences2.dat")));
		assertFalse(Files.exists(second.resolve("random.dat")));
		assertFalse(Files.exists(live(second).resolve("preferences.dat")));
		assertFalse(Files.exists(live(second).resolve("preferences2.dat")));
	}

	@Test
	public void hardLinksReflectWritesFromEitherCharacter() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path first = JagexAccountStorage.prepare(shared, root, "123", false);
		Path second = JagexAccountStorage.prepare(shared, root, "456", false);
		Path firstData = live(first).resolve("main_file_cache.dat2");
		Path secondData = live(second).resolve("main_file_cache.dat2");
		Files.write(firstData, new byte[]{1, 2, 3});
		assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(secondData));
		Files.write(secondData, new byte[]{4});
		assertArrayEquals(new byte[]{4}, Files.readAllBytes(live(shared).resolve("main_file_cache.dat2")));
	}

	@Test
	public void promotesExistingAccountCacheAndFindsExtraNumericIndexes() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path accountCache = live(root.resolve("123").resolve(".runelite"));
		write(accountCache.resolve("main_file_cache.idx25"), "account-existing");
		write(live(shared).resolve("main_file_cache.idx42"), "public-extra");
		write(accountCache.resolve("main_file_cache.idx25.bak"), "non-cache");
		write(live(shared).resolve("main_file_cache.idx"), "no-suffix");
		JagexAccountStorage.prepare(shared, root, "123", false);
		assertEquals("account-existing", read(live(shared).resolve("main_file_cache.idx25")));
		assertTrue(Files.isSameFile(accountCache.resolve("main_file_cache.idx25"), live(shared).resolve("main_file_cache.idx25")));
		assertEquals("public-extra", read(accountCache.resolve("main_file_cache.idx42")));
		assertFalse(Files.exists(live(shared).resolve("main_file_cache.idx25.bak")));
		assertFalse(Files.exists(accountCache.resolve("main_file_cache.idx")));
	}

	@Test
	public void publicCacheWinsButOldAccountContentIsBackedUp() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path accountCache = live(root.resolve("123").resolve(".runelite"));
		Path accountData = accountCache.resolve("main_file_cache.dat2");
		write(live(shared).resolve("main_file_cache.dat2"), "shared");
		write(accountData, "account");
		JagexAccountStorage.prepare(shared, root, "123", false);
		assertEquals("shared", read(accountData));
		List<Path> backups = backups(accountCache);
		assertEquals(1, backups.size());
		assertEquals("account", read(backups.get(0)));
		assertFalse(Files.isSameFile(backups.get(0), accountData));
		Files.write(accountData, new byte[]{1});
		assertEquals("account", read(backups.get(0)));
		JagexAccountStorage.prepare(shared, root, "123", false);
		assertEquals(1, backups(accountCache).size());
	}

	@Test
	public void preservesNonEmptyAccountCacheBeforeReplacingWithEmptyPublicCache() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path cache = live(root.resolve("123").resolve(".runelite"));
		write(live(shared).resolve("main_file_cache.idx0"), "");
		write(cache.resolve("main_file_cache.idx0"), "important-old-cache");
		JagexAccountStorage.prepare(shared, root, "123", false);
		assertEquals(0, Files.size(cache.resolve("main_file_cache.idx0")));
		assertEquals("important-old-cache", read(backups(cache).get(0)));
	}

	@Test
	public void repeatedPreparationKeepsLinksAndIdentityFiles() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path account = JagexAccountStorage.prepare(shared, root, "123", false);
		write(account.resolve("random.dat"), "unchanged");
		assertEquals(account, JagexAccountStorage.prepare(shared, root, "123", false));
		assertEquals("unchanged", read(account.resolve("random.dat")));
		assertTrue(backups(live(account)).isEmpty());
	}

	@Test
	public void concurrentPreparationUsesOneSharedCacheWithoutOverlappingJvmLocks() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try
		{
			List<Callable<Path>> operations = List.of(
				() -> JagexAccountStorage.prepare(shared, root, "123", false),
				() -> JagexAccountStorage.prepare(shared, root, "456", false));
			List<Future<Path>> results = executor.invokeAll(operations);
			assertTrue(Files.isSameFile(live(results.get(0).get()).resolve("main_file_cache.dat2"),
				live(results.get(1).get()).resolve("main_file_cache.dat2")));
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void rejectsInvalidCharacterIdsBeforeCreatingStorage() throws Exception
	{
		Path shared = sharedHome();
		Path root = temporary.getRoot().toPath().resolve("not-created");
		for (String id : new String[]{null, "", "../other", "123/456", "１２３", "12 3", "-123"})
		{
			try
			{
				JagexAccountStorage.prepare(shared, root, id, false);
				fail("Expected invalid character rejection");
			}
			catch (IllegalArgumentException expected)
			{
				assertTrue(expected.getMessage().startsWith("ACCOUNTS_CHARACTER_"));
			}
		}
		assertFalse(Files.exists(root));
	}

	@Test
	public void rejectsSharedHomeInsideAccountsRoot() throws Exception
	{
		Path root = accountsRoot();
		try
		{
			JagexAccountStorage.prepare(root.resolve("123").resolve(".runelite"), root, "123", false);
			fail("Expected overlapping storage rejection");
		}
		catch (IllegalArgumentException expected)
		{
			assertTrue(expected.getMessage().startsWith("ACCOUNTS_DIRECTORY_OVERLAP"));
		}
		assertFalse(Files.exists(root.resolve("123")));
	}

	@Test
	public void rejectsDirectoryNamedAsCacheFileWithoutReplacingIt() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path bad = live(shared).resolve("main_file_cache.idx0");
		Files.createDirectories(bad);
		try
		{
			JagexAccountStorage.prepare(shared, root, "123", false);
			fail("Expected non-file rejection");
		}
		catch (IOException expected)
		{
			assertTrue(expected.getMessage().startsWith("ACCOUNTS_CACHE_ENTRY_INVALID"));
			assertFalse(expected.getMessage().contains(root.toString()));
		}
		assertTrue(Files.isDirectory(bad));
		assertFalse(Files.exists(live(shared).resolve("main_file_cache.dat2")));
	}

	@Test
	public void rejectsSymbolicCacheFilesWithoutChangingTheirTarget() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path external = temporary.newFile("external").toPath();
		Files.write(external, new byte[]{7});
		Path link = live(shared).resolve("main_file_cache.dat2");
		Files.createDirectories(link.getParent());
		createSymbolicLinkOrSkip(link, external);
		try
		{
			JagexAccountStorage.prepare(shared, root, "123", false);
			fail("Expected symbolic-file rejection");
		}
		catch (IOException expected)
		{
			assertTrue(expected.getMessage().startsWith("ACCOUNTS_CACHE_ENTRY_INVALID"));
		}
		assertArrayEquals(new byte[]{7}, Files.readAllBytes(external));
	}

	@Test
	public void rejectsSymbolicCharacterHomeThatAliasesAnotherAccount() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path other = root.resolve("456");
		Files.createDirectories(other);
		createSymbolicLinkOrSkip(root.resolve("123"), other);
		try
		{
			JagexAccountStorage.prepare(shared, root, "123", false);
			fail("Expected character alias rejection");
		}
		catch (IOException expected)
		{
			assertTrue(expected.getMessage().startsWith("ACCOUNTS_DIRECTORY_ALIAS"));
		}
		assertFalse(Files.exists(other.resolve(".runelite")));
	}

	@Test
	public void cleansOnlyRequestedCharacterRandomDatAndCanRepeat() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path account = root.resolve("123").resolve(".runelite");
		Path other = root.resolve("456").resolve(".runelite");
		write(shared.resolve("random.dat"), "public");
		write(account.resolve("random.dat"), "first");
		write(other.resolve("random.dat"), "second");
		try
		{
			JagexAccountStorage.prepare(shared, root, "123", true);
			assertEquals(0, Files.size(account.resolve("random.dat")));
			assertEquals("public", read(shared.resolve("random.dat")));
			assertEquals("second", read(other.resolve("random.dat")));
			JagexAccountStorage.prepare(shared, root, "123", true);
			assertEquals(0, Files.size(account.resolve("random.dat")));
		}
		finally
		{
			account.resolve("random.dat").toFile().setWritable(true, true);
		}
	}

	@Test
	public void refusesCleaningIdentityHardLinkedToPublicHome() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path account = root.resolve("123").resolve(".runelite");
		write(shared.resolve("random.dat"), "public-identity");
		Files.createDirectories(account);
		Files.createLink(account.resolve("random.dat"), shared.resolve("random.dat"));
		try
		{
			JagexAccountStorage.prepare(shared, root, "123", true);
			fail("Expected linked identity rejection");
		}
		catch (IOException expected)
		{
			assertTrue(expected.getMessage().startsWith("ACCOUNTS_IDENTITY_SHARED"));
		}
		assertEquals("public-identity", read(shared.resolve("random.dat")));
	}

	@Test
	public void rejectsAllIdentityHardLinksToPublicHomeWithoutCleaningOrCacheMutation() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		String[] identities = identityNames();
		for (int index = 0; index < identities.length; index++)
		{
			String relative = identities[index];
			Path publicIdentity = shared.resolve(relative);
			write(publicIdentity, "public-identity-" + index);
			String character = Integer.toString(100 + index);
			Path accountIdentity = root.resolve(character).resolve(".runelite").resolve(relative);
			Files.createDirectories(accountIdentity.getParent());
			Files.createLink(accountIdentity, publicIdentity);
			assertIdentityRejected(shared, root, character, "ACCOUNTS_IDENTITY_SHARED");
			assertEquals("public-identity-" + index, read(publicIdentity));
			assertEquals("public-identity-" + index, read(accountIdentity));
			assertFalse(Files.exists(live(shared).resolve("main_file_cache.dat2")));
			assertFalse(Files.exists(live(root.resolve(character).resolve(".runelite"))
				.resolve("main_file_cache.dat2")));
		}
	}

	@Test
	public void rejectsIdentitySymbolicLinksWithoutCleaningOrChangingTheirTargets() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		String[] identities = identityNames();
		for (int index = 0; index < identities.length; index++)
		{
			Path publicIdentity = shared.resolve(identities[index]);
			write(publicIdentity, "public-identity-" + index);
			String character = Integer.toString(100 + index);
			Path accountIdentity = root.resolve(character).resolve(".runelite").resolve(identities[index]);
			Files.createDirectories(accountIdentity.getParent());
			createSymbolicLinkOrSkip(accountIdentity, publicIdentity);
			assertIdentityRejected(shared, root, character, "ACCOUNTS_IDENTITY_INVALID");
			assertTrue(Files.isSymbolicLink(accountIdentity));
			assertEquals("public-identity-" + index, read(publicIdentity));
			assertFalse(Files.exists(live(shared).resolve("main_file_cache.dat2")));
		}
	}

	@Test
	public void rejectsNonRegularIdentityEntriesWithoutCleaning() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		String[] identities = identityNames();
		for (int index = 0; index < identities.length; index++)
		{
			String character = Integer.toString(100 + index);
			Path accountIdentity = root.resolve(character).resolve(".runelite").resolve(identities[index]);
			Files.createDirectories(accountIdentity);
			assertIdentityRejected(shared, root, character, "ACCOUNTS_IDENTITY_INVALID");
			assertTrue(Files.isDirectory(accountIdentity));
			assertFalse(Files.exists(live(shared).resolve("main_file_cache.dat2")));
		}
	}

	@Test
	public void rejectsPreferenceHardLinkAcrossRootAndLiveCompatibilityLocations() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path publicIdentity = shared.resolve("preferences.dat");
		write(publicIdentity, "public-legacy-preferences");
		Path accountIdentity = live(root.resolve("123").resolve(".runelite")).resolve("preferences.dat");
		Files.createDirectories(accountIdentity.getParent());
		Files.createLink(accountIdentity, publicIdentity);
		assertIdentityRejected(shared, root, "123", "ACCOUNTS_IDENTITY_SHARED");
		assertEquals("public-legacy-preferences", read(publicIdentity));
		assertFalse(Files.exists(live(shared).resolve("main_file_cache.dat2")));
	}

	@Test
	public void leavesAllIndependentIdentityContentsAndFileIdentityUnchangedWithoutCleaning() throws Exception
	{
		Path shared = sharedHome();
		Path root = accountsRoot();
		Path account = root.resolve("123").resolve(".runelite");
		String[] identities = identityNames();
		for (int index = 0; index < identities.length; index++)
		{
			write(shared.resolve(identities[index]), "public-" + index);
			write(account.resolve(identities[index]), "account-" + index);
		}
		JagexAccountStorage.prepare(shared, root, "123", false);
		JagexAccountStorage.prepare(shared, root, "123", false);
		for (int index = 0; index < identities.length; index++)
		{
			Path accountIdentity = account.resolve(identities[index]);
			Path publicIdentity = shared.resolve(identities[index]);
			assertEquals("account-" + index, read(accountIdentity));
			assertEquals("public-" + index, read(publicIdentity));
			assertFalse(Files.isSameFile(accountIdentity, publicIdentity));
		}
	}

	private static String[] identityNames()
	{
		return new String[]{"random.dat", "preferences.dat", "preferences2.dat",
			"jagexcache/oldschool/LIVE/preferences.dat", "jagexcache/oldschool/LIVE/preferences2.dat"};
	}

	private static void assertIdentityRejected(Path shared, Path root, String character, String code) throws Exception
	{
		try
		{
			JagexAccountStorage.prepare(shared, root, character, false);
			fail("Expected identity alias or invalid file rejection");
		}
		catch (IOException expected)
		{
			assertTrue(expected.getMessage(), expected.getMessage().startsWith(code));
			assertFalse(expected.getMessage().contains(root.toString()));
			assertFalse(expected.getMessage().contains(shared.toString()));
		}
	}

	private Path sharedHome() throws IOException
	{
		return temporary.newFolder("shared").toPath().toAbsolutePath().normalize();
	}

	private Path accountsRoot() throws IOException
	{
		return temporary.newFolder("accounts").toPath().toAbsolutePath().normalize();
	}

	private static Path live(Path home)
	{
		return home.resolve("jagexcache").resolve("oldschool").resolve("LIVE");
	}

	private static void write(Path file, String value) throws IOException
	{
		Files.createDirectories(file.getParent());
		Files.write(file, value.getBytes(StandardCharsets.UTF_8));
	}

	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
	}

	private static List<Path> backups(Path cache) throws IOException
	{
		try (Stream<Path> files = Files.list(cache))
		{
			return files.filter(path -> path.getFileName().toString().contains(".microbot-backup-"))
				.collect(Collectors.toList());
		}
	}

	private static void createSymbolicLinkOrSkip(Path link, Path target)
	{
		try
		{
			Files.createSymbolicLink(link, target);
		}
		catch (IOException | UnsupportedOperationException | SecurityException unavailable)
		{
			Assume.assumeNoException("Symbolic links are unavailable on this test volume", unavailable);
		}
	}
}
