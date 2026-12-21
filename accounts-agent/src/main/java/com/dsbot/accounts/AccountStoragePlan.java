package com.dsbot.accounts;

import java.nio.file.Path;

/** Process-wide storage identity, installed before the application starts. */
final class AccountStoragePlan
{
	final Path accountsRoot;
	final String characterId;
	final boolean cleanRandomDat;

	AccountStoragePlan(Path accountsRoot, String characterId, boolean cleanRandomDat)
	{
		this.accountsRoot = accountsRoot;
		this.characterId = characterId;
		this.cleanRandomDat = cleanRandomDat;
	}
}
