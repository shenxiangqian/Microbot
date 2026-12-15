/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.consolecustomizer;

import ch.qos.logback.classic.Level;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.inject.Singleton;

/**
 * Bridges Logback events to character ranges in the console's plain Swing
 * document. Logback records events before the console batches them onto the
 * EDT, so formatted text is used as the stable join key.
 */
@Singleton
final class ConsoleLogColorRegistry
{
	private static final int MAX_PENDING_EVENTS = 4096;
	private static final int MAX_REORDER_MISSES = 16;

	private final List<PendingLog> pendingLogs = new ArrayList<>();
	private final List<ColorRange> colorRanges = new ArrayList<>();

	synchronized void record(String formattedText, Level level)
	{
		String normalized = normalize(formattedText);
		if (normalized.isEmpty())
		{
			return;
		}

		pendingLogs.add(new PendingLog(normalized, level));
		if (pendingLogs.size() > MAX_PENDING_EVENTS)
		{
			pendingLogs.remove(0);
		}
	}

	synchronized void insert(int offset, String insertedText)
	{
		if (insertedText == null || insertedText.isEmpty())
		{
			return;
		}

		shiftForInsertion(offset, insertedText.length());

		int searchFrom = 0;
		while (searchFrom < insertedText.length() && !pendingLogs.isEmpty())
		{
			Match match = findNextMatch(insertedText, searchFrom);
			if (match == null)
			{
				break;
			}

			PendingLog pendingLog = pendingLogs.remove(match.pendingIndex);
			ageSkippedLogs(match.pendingIndex);
			colorRanges.add(new ColorRange(
				offset + match.textOffset,
				offset + match.textOffset + pendingLog.text.length(),
				pendingLog.level));
			searchFrom = match.textOffset + pendingLog.text.length();
		}

		normalizeRanges();
	}

	synchronized void remove(int offset, int length)
	{
		if (length <= 0)
		{
			return;
		}

		int removalEnd = offset + length;
		List<ColorRange> adjusted = new ArrayList<>(colorRanges.size());
		for (ColorRange range : colorRanges)
		{
			if (range.end <= offset)
			{
				adjusted.add(range);
			}
			else if (range.start >= removalEnd)
			{
				adjusted.add(range.shift(-length));
			}
			else
			{
				int newStart = range.start < offset ? range.start : offset;
				int newEnd = range.end <= removalEnd ? offset : range.end - length;
				if (newEnd > newStart)
				{
					adjusted.add(new ColorRange(newStart, newEnd, range.level));
				}
			}
		}

		colorRanges.clear();
		colorRanges.addAll(adjusted);
		normalizeRanges();
	}

	synchronized ColorSegment segmentAt(int offset, int limit)
	{
		int low = 0;
		int high = colorRanges.size() - 1;
		while (low <= high)
		{
			int middle = (low + high) >>> 1;
			ColorRange range = colorRanges.get(middle);
			if (offset < range.start)
			{
				high = middle - 1;
			}
			else if (offset >= range.end)
			{
				low = middle + 1;
			}
			else
			{
				return new ColorSegment(range.level, Math.min(limit, range.end));
			}
		}

		int end = low < colorRanges.size()
			? Math.min(limit, colorRanges.get(low).start)
			: limit;
		return new ColorSegment(null, end);
	}

	synchronized void reset()
	{
		pendingLogs.clear();
		colorRanges.clear();
	}

	synchronized int pendingCount()
	{
		return pendingLogs.size();
	}

	private Match findNextMatch(String insertedText, int searchFrom)
	{
		PendingLog first = pendingLogs.get(0);
		int firstOffset = insertedText.indexOf(first.text, searchFrom);
		if (firstOffset == searchFrom)
		{
			return new Match(0, firstOffset);
		}

		Match best = firstOffset < 0 ? null : new Match(0, firstOffset);
		// The console may discard any number of buffered events before inserting
		// a batch. A small lookahead then leaves every later event out of reach:
		// skipped entries age only after a successful match. Recover against the
		// entire bounded queue, keeping the in-order fast path above. Require a
		// complete event so a cropped stack trace or plain stdout stays uncolored.
		for (int i = 1; i < pendingLogs.size(); i++)
		{
			int searchEnd = best == null ? insertedText.length() : best.textOffset;
			int textOffset = indexOfBefore(
				insertedText,
				pendingLogs.get(i).text,
				searchFrom,
				searchEnd);
			if (textOffset >= 0)
			{
				best = new Match(i, textOffset);
				if (textOffset == searchFrom)
				{
					break;
				}
			}
		}
		return best;
	}

	private void ageSkippedLogs(int matchedIndex)
	{
		for (int i = matchedIndex - 1; i >= 0; i--)
		{
			PendingLog skipped = pendingLogs.get(i);
			if (++skipped.reorderMisses >= MAX_REORDER_MISSES)
			{
				pendingLogs.remove(i);
			}
		}
	}

	private static int indexOfBefore(
		String text,
		String expected,
		int from,
		int exclusiveEnd)
	{
		int offset = text.indexOf(expected, from);
		return offset >= 0 && offset < exclusiveEnd ? offset : -1;
	}

	private void shiftForInsertion(int offset, int length)
	{
		List<ColorRange> shifted = new ArrayList<>(colorRanges.size() + 1);
		for (ColorRange range : colorRanges)
		{
			if (range.end <= offset)
			{
				shifted.add(range);
			}
			else if (range.start >= offset)
			{
				shifted.add(range.shift(length));
			}
			else
			{
				shifted.add(new ColorRange(range.start, offset, range.level));
				shifted.add(new ColorRange(
					offset + length,
					range.end + length,
					range.level));
			}
		}
		colorRanges.clear();
		colorRanges.addAll(shifted);
	}

	private void normalizeRanges()
	{
		if (colorRanges.size() < 2)
		{
			return;
		}

		colorRanges.sort(Comparator.comparingInt(range -> range.start));
		List<ColorRange> normalized = new ArrayList<>(colorRanges.size());
		for (ColorRange range : colorRanges)
		{
			if (range.end <= range.start)
			{
				continue;
			}

			int lastIndex = normalized.size() - 1;
			if (lastIndex >= 0)
			{
				ColorRange previous = normalized.get(lastIndex);
				if (previous.end == range.start && previous.level == range.level)
				{
					normalized.set(lastIndex, new ColorRange(
						previous.start,
						range.end,
						range.level));
					continue;
				}
			}
			normalized.add(range);
		}

		colorRanges.clear();
		colorRanges.addAll(normalized);
	}

	private static String normalize(String text)
	{
		return text == null ? "" : text.replace("\r", "");
	}

	static final class ColorSegment
	{
		private final Level level;
		private final int end;

		private ColorSegment(Level level, int end)
		{
			this.level = level;
			this.end = end;
		}

		Level getLevel()
		{
			return level;
		}

		int getEnd()
		{
			return end;
		}
	}

	private static final class PendingLog
	{
		private final String text;
		private final Level level;
		private int reorderMisses;

		private PendingLog(String text, Level level)
		{
			this.text = text;
			this.level = level;
		}
	}

	private static final class ColorRange
	{
		private final int start;
		private final int end;
		private final Level level;

		private ColorRange(int start, int end, Level level)
		{
			this.start = start;
			this.end = end;
			this.level = level;
		}

		private ColorRange shift(int amount)
		{
			return new ColorRange(start + amount, end + amount, level);
		}
	}

	private static final class Match
	{
		private final int pendingIndex;
		private final int textOffset;

		private Match(int pendingIndex, int textOffset)
		{
			this.pendingIndex = pendingIndex;
			this.textOffset = textOffset;
		}
	}
}
