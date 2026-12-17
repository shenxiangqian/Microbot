/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import java.util.Collections;
import java.util.List;

final class BankValueHighlighterCandidateSnapshot
{
	private final boolean bankOpen;
	private final List<BankValueHighlighterCandidate> candidates;

	BankValueHighlighterCandidateSnapshot(boolean bankOpen, List<BankValueHighlighterCandidate> candidates)
	{
		this.bankOpen = bankOpen;
		this.candidates = Collections.unmodifiableList(candidates);
	}

	boolean isBankOpen()
	{
		return bankOpen;
	}

	List<BankValueHighlighterCandidate> getCandidates()
	{
		return candidates;
	}
}
