package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class JagexCharacterInputTest
{
	@Test
	public void acceptsThreeColumnsAndPreservesOriginalRowsAndDuplicateLabels()
	{
		List<JagexCharacterInput> entries = JagexCharacterInput.parse(
			" 甲 ---- sample-session-a ---- 0042 \r\n\r\n甲\tsample-session-b\t" + Long.MAX_VALUE + "\n");
		assertEquals(2, entries.size());
		assertTrue(entries.get(0).valid);
		assertEquals(0, entries.get(0).rowIndex);
		assertEquals(1, entries.get(0).lineNumber);
		assertEquals("甲", entries.get(0).account);
		assertEquals("sample-session-a", entries.get(0).sessionId);
		assertEquals("42", entries.get(0).characterId);
		assertEquals(1, entries.get(1).rowIndex);
		assertEquals(3, entries.get(1).lineNumber);
		assertEquals("甲", entries.get(1).account);
		assertEquals(Long.toString(Long.MAX_VALUE), entries.get(1).characterId);
	}

	@Test
	public void invalidRowsDiscardAllOriginalFields()
	{
		String[] malformed = {"甲----sample-session", "甲----sample-session----0",
			"甲----sample-session-----3", "甲----sample-session----+3",
			"甲----sample-session----9223372036854775808", "甲----sample-session----3.2",
			"甲----sample-session----1----extra", "甲\tsample-session\t1\t",
			"甲\tsample-session----1", "----sample-session----1", "甲--------1"};
		List<JagexCharacterInput> entries = JagexCharacterInput.parse(String.join("\n", malformed));
		assertEquals(malformed.length, entries.size());
		for (int i = 0; i < entries.size(); i++)
		{
			JagexCharacterInput entry = entries.get(i);
			assertFalse(entry.valid);
			assertEquals("第 " + (i + 1) + " 行", entry.account);
			assertNull(entry.sessionId);
			assertNull(entry.characterId);
		}
	}

	@Test
	public void nullOrBlankInputHasNoRows()
	{
		assertTrue(JagexCharacterInput.parse(null).isEmpty());
		assertTrue(JagexCharacterInput.parse(" \n\t\r\n").isEmpty());
	}
}
