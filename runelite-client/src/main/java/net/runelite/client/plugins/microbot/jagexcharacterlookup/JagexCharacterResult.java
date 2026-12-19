package net.runelite.client.plugins.microbot.jagexcharacterlookup;

/** A credential-free update associated with one original input row. */
final class JagexCharacterResult
{
	final int rowIndex;
	final String displayName;
	final String status;
	final Integer loginIndex;
	final boolean terminal;

	JagexCharacterResult(int rowIndex, String status, Integer loginIndex, boolean terminal)
	{
		this(rowIndex, null, status, loginIndex, terminal);
	}

	JagexCharacterResult(int rowIndex, String displayName, String status, Integer loginIndex, boolean terminal)
	{
		this.rowIndex = rowIndex;
		this.displayName = displayName;
		this.status = status;
		this.loginIndex = loginIndex;
		this.terminal = terminal;
	}
}
