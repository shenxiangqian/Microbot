package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import javax.swing.table.AbstractTableModel;

/** Table data deliberately contains no session credentials or character identifiers. */
final class JagexCharacterResultTableModel extends AbstractTableModel
{
	private static final String[] COLUMNS = {"账号", "角色名", "结果", "loginIndex"};

	private final List<Row> rows = new ArrayList<>();
	private int completed;
	private int invalid;

	void reset(List<JagexCharacterInput> entries)
	{
		rows.clear();
		completed = 0;
		invalid = 0;
		for (JagexCharacterInput entry : entries)
		{
			rows.add(new Row(entry.account, !entry.valid));
			if (!entry.valid)
			{
				invalid++;
			}
		}
		completed = invalid;
		fireTableDataChanged();
	}

	void apply(JagexCharacterResult update)
	{
		if (update.rowIndex < 0 || update.rowIndex >= rows.size())
		{
			return;
		}
		Row row = rows.get(update.rowIndex);
		if (row.terminal)
		{
			return;
		}
		if (update.displayName != null)
		{
			row.displayName = update.displayName.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ").strip();
		}
		row.status = update.status;
		row.loginIndex = update.loginIndex;
		row.terminal = update.terminal;
		if (row.terminal)
		{
			completed++;
		}
		fireTableRowsUpdated(update.rowIndex, update.rowIndex);
	}

	void stopPending(String reason)
	{
		if (completed == rows.size())
		{
			return;
		}
		for (Row row : rows)
		{
			if (!row.terminal)
			{
				row.status = reason;
				row.terminal = true;
			}
		}
		completed = rows.size();
		fireTableRowsUpdated(0, rows.size() - 1);
	}

	int completedCount()
	{
		return completed;
	}

	int invalidCount()
	{
		return invalid;
	}

	@Override
	public int getColumnCount()
	{
		return COLUMNS.length;
	}

	@Override
	public String getColumnName(int column)
	{
		return COLUMNS[column];
	}

	@Override
	public int getRowCount()
	{
		return rows.size();
	}

	@Override
	public String getValueAt(int row, int column)
	{
		Row result = rows.get(row);
		switch (column)
		{
			case 0:
				return result.account;
			case 1:
				return result.displayName == null || result.displayName.isBlank() ? "—" : result.displayName;
			case 2:
				return result.status;
			case 3:
				return result.loginIndex == null ? "—" : result.loginIndex.toString();
			default:
				throw new IndexOutOfBoundsException(column);
		}
	}

	String exportText()
	{
		StringJoiner lines = new StringJoiner(System.lineSeparator());
		for (int i = 0; i < rows.size(); i++)
		{
			lines.add(exportRow(i));
		}
		return lines.toString();
	}

	String exportRow(int row)
	{
		return String.join("----", getValueAt(row, 0), getValueAt(row, 1), getValueAt(row, 2), getValueAt(row, 3));
	}

	private static final class Row
	{
		private final String account;
		private String displayName;
		private String status;
		private Integer loginIndex;
		private boolean terminal;

		private Row(String account, boolean invalid)
		{
			this.account = account;
			this.status = invalid ? "格式错误" : "等待查询";
			this.terminal = invalid;
		}
	}
}
