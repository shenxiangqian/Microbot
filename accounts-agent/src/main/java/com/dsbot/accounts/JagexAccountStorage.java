/*
 * Copyright (c) 2026 Microbot
 * All rights reserved.
 */
package com.dsbot.accounts;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

/** Prepares per-character Jagex homes while sharing only resource-cache files. */
public final class JagexAccountStorage
{
	private static final String DATA = "main_file_cache.dat2";
	private static final String INDEX = "main_file_cache.idx";
	private static final String BACKUP_SUFFIX = ".microbot-backup-";
	private static final String[] IDENTITY_FILES = {
		"random.dat", "preferences.dat", "preferences2.dat",
		"jagexcache/oldschool/LIVE/preferences.dat", "jagexcache/oldschool/LIVE/preferences2.dat"
	};

	private JagexAccountStorage()
	{
	}

	/**
	 * Call after the original cache migration and before game initialization, off the client thread.
	 * The lock protects preparation only. A failure can leave already-prepared links in place.
	 * No existing preferences or identity files are imported from the shared home.
	 */
	public static synchronized Path prepare(Path sharedRuneLiteDirectory, Path accountsRoot,
		String characterId, boolean cleanRandomDat) throws IOException
	{
		validateCharacterId(characterId);
		if (sharedRuneLiteDirectory == null || accountsRoot == null)
		{
			throw new IllegalArgumentException("ACCOUNTS_DIRECTORY_REQUIRED: Both storage directories are required.");
		}
		try
		{
			Path shared = sharedRuneLiteDirectory.toAbsolutePath().normalize();
			Path root = accountsRoot.toAbsolutePath().normalize();
			Path account = root.resolve(characterId).resolve(".runelite");
			validateDirectories(shared, root, account);
			Path sharedCache = liveCache(shared);
			Path accountCache = liveCache(account);
			Files.createDirectories(sharedCache);
			Files.createDirectories(accountCache);
			// Recheck real locations after creation, including existing junctions/symbolic aliases.
			validateDirectories(shared, root, account);
			validateCacheLocation(shared, sharedCache);
			validateCacheLocation(account, accountCache);

			Path lockPath = shared.resolve("jagexcache").resolve(".microbot-cache-links.lock");
			if (Files.exists(lockPath, LinkOption.NOFOLLOW_LINKS))
			{
				validateRegularFile(lockPath);
			}
			try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE,
				StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
				FileLock ignored = channel.lock())
			{
				// Existing aliases must fail even when identity cleaning was not requested.
				// Check before touching any resource-cache file; never migrate identity files.
				validateIdentityFiles(shared, account);
				Set<String> names = cacheNames(sharedCache, accountCache);
				// Reject invalid entries before making any cache-file changes.
				for (String name : names)
				{
					validateIfPresent(sharedCache.resolve(name));
					validateIfPresent(accountCache.resolve(name));
				}
				verifyHardLinks(sharedCache, accountCache);
				for (String name : names)
				{
					synchronizeFile(sharedCache.resolve(name), accountCache.resolve(name));
				}
				if (cleanRandomDat)
				{
					cleanRandomDat(account.resolve("random.dat"), shared.resolve("random.dat"));
				}
			}
			return account;
		}
		catch (StorageException failure)
		{
			throw failure;
		}
		catch (IOException | UnsupportedOperationException | SecurityException failure)
		{
			// FileSystemException messages/causes can contain account paths. Report the type only.
			throw new StorageException("ACCOUNTS_STORAGE_IO: Cannot prepare account storage. Check directory permissions"
				+ " and same-volume hard-link support (" + failure.getClass().getSimpleName() + ").");
		}
	}

	private static void validateCharacterId(String characterId)
	{
		if (characterId == null || characterId.isEmpty())
		{
			throw new IllegalArgumentException("ACCOUNTS_CHARACTER_REQUIRED: --accounts-root requires --character-id.");
		}
		for (int i = 0; i < characterId.length(); i++)
		{
			char value = characterId.charAt(i);
			if (value < '0' || value > '9')
			{
				throw new IllegalArgumentException("ACCOUNTS_CHARACTER_INVALID: Character ID must contain only ASCII digits.");
			}
		}
	}

	private static void validateDirectories(Path shared, Path root, Path account) throws IOException
	{
		Path realShared = resolveRealLocation(shared);
		Path realRoot = resolveRealLocation(root);
		Path realAccount = resolveRealLocation(account);
		if (shared.startsWith(root) || realShared.startsWith(realRoot)
			|| realShared.startsWith(realAccount) || realAccount.startsWith(realShared)
			|| !realAccount.startsWith(realRoot) || realAccount.equals(realRoot))
		{
			throw new IllegalArgumentException("ACCOUNTS_DIRECTORY_OVERLAP: Keep the shared RuneLite home and account"
				+ " storage separate; do not use a character-specific user.home.");
		}
		// Existing per-character aliases could silently share one identity directory across characters.
		if (Files.isSymbolicLink(account.getParent()) || Files.isSymbolicLink(account))
		{
			throw new StorageException("ACCOUNTS_DIRECTORY_ALIAS: Character storage must not be a symbolic link.");
		}
		Path expectedAccount = realRoot.resolve(account.getParent().getFileName()).resolve(".runelite");
		if (!realAccount.equals(expectedAccount))
		{
			throw new StorageException("ACCOUNTS_DIRECTORY_ALIAS: Character storage must resolve inside its own directory.");
		}
	}

	/** Resolve existing ancestors, so non-existent leaf directories still get physical overlap checks. */
	private static Path resolveRealLocation(Path path) throws IOException
	{
		Deque<Path> missing = new ArrayDeque<>();
		Path existing = path;
		while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS))
		{
			if (existing.getParent() == null)
			{
				throw new StorageException("ACCOUNTS_DIRECTORY_INVALID: No accessible storage ancestor.");
			}
			missing.push(existing.getFileName());
			existing = existing.getParent();
		}
		Path resolved = existing.toRealPath();
		while (!missing.isEmpty())
		{
			resolved = resolved.resolve(missing.pop());
		}
		return resolved;
	}

	private static Path liveCache(Path home)
	{
		return home.resolve("jagexcache").resolve("oldschool").resolve("LIVE");
	}

	private static void validateCacheLocation(Path home, Path cache) throws IOException
	{
		Path expected = home.toRealPath();
		for (Path component : home.relativize(cache))
		{
			expected = expected.resolve(component);
			if (!expected.toRealPath().equals(expected))
			{
				throw new StorageException("ACCOUNTS_CACHE_ALIAS: Cache directories must not redirect to another location.");
			}
		}
	}

	private static Set<String> cacheNames(Path shared, Path account) throws IOException
	{
		Set<String> names = new TreeSet<>();
		names.add(DATA);
		for (int index = 0; index <= 24; index++)
		{
			names.add(INDEX + index);
		}
		names.add(INDEX + 255);
		collectNames(shared, names);
		collectNames(account, names);
		return names;
	}

	private static void collectNames(Path directory, Set<String> names) throws IOException
	{
		try (Stream<Path> files = Files.list(directory))
		{
			files.map(path -> path.getFileName().toString()).filter(JagexAccountStorage::isCacheName)
				.forEach(names::add);
		}
	}

	private static boolean isCacheName(String name)
	{
		if (DATA.equals(name))
		{
			return true;
		}
		if (!name.startsWith(INDEX) || name.length() == INDEX.length())
		{
			return false;
		}
		for (int i = INDEX.length(); i < name.length(); i++)
		{
			if (name.charAt(i) < '0' || name.charAt(i) > '9')
			{
				return false;
			}
		}
		return true;
	}

	private static void validateIfPresent(Path file) throws IOException
	{
		if (Files.exists(file, LinkOption.NOFOLLOW_LINKS))
		{
			validateRegularFile(file);
		}
	}

	private static void validateIdentityFiles(Path shared, Path account) throws IOException
	{
		for (String relative : IDENTITY_FILES)
		{
			Path identity = account.resolve(relative);
			if (!Files.exists(identity, LinkOption.NOFOLLOW_LINKS))
			{
				continue;
			}
			if (!Files.isRegularFile(identity, LinkOption.NOFOLLOW_LINKS))
			{
				throw new StorageException("ACCOUNTS_IDENTITY_INVALID: Identity and preference files must be regular"
					+ " files without symbolic links.");
			}
			// Compare both root and LIVE compatibility locations, not only the same relative name.
			for (String publicRelative : IDENTITY_FILES)
			{
				Path publicIdentity = shared.resolve(publicRelative);
				if (Files.exists(publicIdentity) && Files.isSameFile(identity, publicIdentity))
				{
					throw new StorageException("ACCOUNTS_IDENTITY_SHARED: Identity and preference files must not be"
						+ " linked to the shared RuneLite home.");
				}
			}
		}
	}

	private static void validateRegularFile(Path file) throws IOException
	{
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
		{
			throw new StorageException("ACCOUNTS_CACHE_ENTRY_INVALID: Expected a regular file, without symbolic links.");
		}
	}

	private static void verifyHardLinks(Path shared, Path account) throws IOException
	{
		Path source = Files.createTempFile(shared, ".microbot-link-check-", ".tmp");
		Path link = account.resolve(".microbot-link-check-" + UUID.randomUUID());
		try
		{
			Files.createLink(link, source);
			if (!Files.isSameFile(link, source))
			{
				throw new StorageException("ACCOUNTS_HARD_LINK_FAILED: File system did not create a shared cache link.");
			}
		}
		finally
		{
			Files.deleteIfExists(link);
			Files.deleteIfExists(source);
		}
	}

	private static void synchronizeFile(Path shared, Path account) throws IOException
	{
		boolean sharedExists = Files.exists(shared, LinkOption.NOFOLLOW_LINKS);
		boolean accountExists = Files.exists(account, LinkOption.NOFOLLOW_LINKS);
		if (!sharedExists)
		{
			if (accountExists)
			{
				Files.createLink(shared, account);
			}
			else
			{
				Files.createFile(shared);
			}
		}
		if (accountExists && Files.isSameFile(shared, account))
		{
			return;
		}
		if (accountExists)
		{
			// Copy rather than link the backup: later writes to an old open handle must not alter it.
			Path backup = account.resolveSibling(account.getFileName() + BACKUP_SUFFIX + UUID.randomUUID());
			Files.copy(account, backup);
			replaceWithHardLink(account, shared);
		}
		else
		{
			Files.createLink(account, shared);
		}
	}

	private static void replaceWithHardLink(Path link, Path target) throws IOException
	{
		Path temporary = link.resolveSibling("." + link.getFileName() + ".microbot-link-" + UUID.randomUUID());
		try
		{
			Files.createLink(temporary, target);
			moveReplacing(temporary, link);
		}
		finally
		{
			Files.deleteIfExists(temporary);
		}
	}

	private static void moveReplacing(Path source, Path target) throws IOException
	{
		try
		{
			Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (AtomicMoveNotSupportedException ignored)
		{
			Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static void cleanRandomDat(Path random, Path sharedRandom) throws IOException
	{
		if (Files.exists(random, LinkOption.NOFOLLOW_LINKS))
		{
			validateRegularFile(random);
			if (Files.exists(sharedRandom, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(random, sharedRandom))
			{
				throw new StorageException("ACCOUNTS_IDENTITY_SHARED: Refusing to clean an identity file linked to the public home.");
			}
		}
		Path fresh = Files.createTempFile(random.getParent(), ".microbot-random-", ".tmp");
		try
		{
			// Replace the file rather than truncating a possibly hard-linked identity file.
			if (!fresh.toFile().setReadOnly())
			{
				throw new StorageException("ACCOUNTS_RANDOM_READ_ONLY: Cannot mark the new identity file read-only.");
			}
			boolean restoreReadOnly = Files.exists(random, LinkOption.NOFOLLOW_LINKS) && !random.toFile().canWrite();
			if (restoreReadOnly && !random.toFile().setWritable(true, true))
			{
				throw new StorageException("ACCOUNTS_RANDOM_REPLACE: Cannot replace the existing read-only identity file.");
			}
			try
			{
				moveReplacing(fresh, random);
			}
			catch (IOException failure)
			{
				if (restoreReadOnly)
				{
					random.toFile().setReadOnly();
				}
				throw failure;
			}
		}
		finally
		{
			if (Files.exists(fresh, LinkOption.NOFOLLOW_LINKS))
			{
				fresh.toFile().setWritable(true, true);
				Files.deleteIfExists(fresh);
			}
		}
	}

	private static final class StorageException extends IOException
	{
		private StorageException(String message)
		{
			super(message);
		}
	}
}
