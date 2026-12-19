package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/** A parsed input row. Credentials are kept only for the running batch, never in table data. */
final class JagexCharacterInput
{
	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	final int rowIndex;
	final int lineNumber;
	final String account;
	final String sessionId;
	final String characterId;
	final boolean valid;

	private JagexCharacterInput(int rowIndex, int lineNumber, String account, String sessionId, String characterId,
		boolean valid)
	{
		this.rowIndex = rowIndex;
		this.lineNumber = lineNumber;
		this.account = account;
		this.sessionId = sessionId;
		this.characterId = characterId;
		this.valid = valid;
	}

	static List<JagexCharacterInput> parse(String input)
	{
		List<JagexCharacterInput> entries = new ArrayList<>();
		String[] lines = (input == null ? "" : input).split("\\R", -1);
		for (int i = 0; i < lines.length; i++)
		{
			String line = lines[i];
			if (line.isBlank())
			{
				continue;
			}
			String[] fields = line.indexOf('\t') >= 0 ? line.split("\\t", -1) : line.split("----", -1);
			boolean valid = fields.length == 3 && !fields[0].isBlank() && !fields[1].isBlank()
				&& (line.indexOf('\t') < 0 || !line.contains("----"));
			long id = 0;
			if (valid && DIGITS.matcher(fields[2].strip()).matches())
			{
				try
				{
					id = Long.parseLong(fields[2].strip());
				}
				catch (NumberFormatException overflow)
				{
					// The original row can contain a session credential. Never include it in diagnostics.
				}
			}
			valid &= id > 0;
			entries.add(new JagexCharacterInput(entries.size(), i + 1,
				valid ? fields[0].strip() : "第 " + (i + 1) + " 行",
				valid ? fields[1].strip() : null, valid ? Long.toString(id) : null, valid));
		}
		return Collections.unmodifiableList(entries);
	}
}
