package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import net.runelite.client.ui.ColorScheme;

final class JagexCharacterLookupPanel extends JPanel
{
	private static final String ALL_RESULTS = "全部";
	private static final int RESULT_COLUMN = 2;
	private final BatchStarter starter;
	private final JagexCharacterResultTableModel results = new JagexCharacterResultTableModel();
	private final JTable table = new JTable(results);
	private final TableRowSorter<JagexCharacterResultTableModel> sorter = new TableRowSorter<>(results);
	private final JComboBox<String> resultFilter = new JComboBox<>();
	private final JLabel filterCount = new JLabel();
	private boolean refreshingFilter;
	private final JTextArea input = new JTextArea(5, 36);
	private final JButton start = new JButton("开始查询");
	private final JButton stop = new JButton("停止");
	private final JButton copy = new JButton("复制结果");
	private final JProgressBar progress = new JProgressBar();
	private final JLabel summary = new JLabel("等待输入");
	private Run pending;

	JagexCharacterLookupPanel(BatchStarter starter)
	{
		super(new BorderLayout(0, 12));
		this.starter = starter;
		setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

		JPanel form = new JPanel(new BorderLayout(0, 8));
		JLabel hint = new JLabel("<html>每行输入 账号----sessionId----角色ID，也支持三列 Tab 文本<br>"
			+ "点击开始后逐条登录查询，成功退出后继续下一条。</html>");
		hint.setLabelFor(input);
		form.add(hint, BorderLayout.NORTH);
		input.setTabSize(4);
		input.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
		input.getAccessibleContext().setAccessibleName("账号列表");
		form.add(new JScrollPane(input), BorderLayout.CENTER);

		JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
		start.addActionListener(event -> startQuery());
		stop.addActionListener(event -> stopQuery());
		JButton clear = new JButton("清空");
		clear.addActionListener(event -> clear());
		actions.add(start);
		actions.add(stop);
		actions.add(clear);
		progress.setStringPainted(true);
		progress.setPreferredSize(new Dimension(155, start.getPreferredSize().height));
		JPanel controls = new JPanel(new BorderLayout(12, 0));
		controls.add(actions, BorderLayout.WEST);
		controls.add(progress, BorderLayout.CENTER);
		form.add(controls, BorderLayout.SOUTH);
		add(form, BorderLayout.NORTH);

		table.setRowSorter(sorter);
		sorter.setSortsOnUpdates(true);
		for (int column = 0; column < results.getColumnCount(); column++)
		{
			sorter.setSortable(column, false);
		}
		table.setRowHeight(Math.max(26, table.getRowHeight()));
		table.setFillsViewportHeight(true);
		table.setPreferredScrollableViewportSize(new Dimension(740, table.getRowHeight() * 8));
		table.getTableHeader().setReorderingAllowed(false);
		table.getColumnModel().getColumn(3).setPreferredWidth(100);
		table.getColumnModel().getColumn(3).setMaxWidth(130);
		table.setDefaultRenderer(Object.class, new ResultRenderer());
		table.getAccessibleContext().setAccessibleName("查询结果");
		JPanel output = new JPanel(new BorderLayout(0, 8));
		JPanel outputHeader = new JPanel(new BorderLayout(0, 8));
		outputHeader.add(new JLabel("结果按输入顺序更新。loginIndex 为该账号当次登录读数，— 表示尚无读数。"),
			BorderLayout.NORTH);
		JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
		JLabel filterLabel = new JLabel("按结果筛选");
		filterLabel.setLabelFor(resultFilter);
		resultFilter.getAccessibleContext().setAccessibleName("按结果筛选");
		filterCount.getAccessibleContext().setAccessibleName("筛选计数");
		resultFilter.addItem(ALL_RESULTS);
		resultFilter.setPrototypeDisplayValue("登录会话失效（HTTP 401）");
		resultFilter.addActionListener(event ->
		{
			if (!refreshingFilter)
			{
				applyFilter();
			}
		});
		filters.add(filterLabel);
		filters.add(resultFilter);
		filters.add(filterCount);
		outputHeader.add(filters, BorderLayout.SOUTH);
		output.add(outputHeader, BorderLayout.NORTH);
		output.add(new JScrollPane(table), BorderLayout.CENTER);
		add(output, BorderLayout.CENTER);

		JPanel footer = new JPanel(new BorderLayout(12, 0));
		footer.add(summary, BorderLayout.CENTER);
		copy.addActionListener(event -> copyResults());
		footer.add(copy, BorderLayout.EAST);
		add(footer, BorderLayout.SOUTH);
		refresh("等待输入");
	}

	private void startQuery()
	{
		if (pending != null)
		{
			return;
		}
		List<JagexCharacterInput> entries = JagexCharacterInput.parse(input.getText());
		results.reset(entries);
		if (results.completedCount() == results.getRowCount())
		{
			refresh(results.getRowCount() == 0 ? "请先输入账号列表" : "请检查三列输入格式");
			return;
		}
		Run run = new Run();
		pending = run;
		refresh("正在查询");
		try
		{
			run.cancel = Objects.requireNonNull(starter.start(entries,
				update -> SwingUtilities.invokeLater(() -> update(run, update)),
				() -> SwingUtilities.invokeLater(() -> finished(run))));
		}
		catch (RuntimeException ex)
		{
			// A callback exception can contain credentials. Present a fixed message only.
			pending = null;
			results.stopPending("无法开始查询");
			refresh("无法开始查询，请稍后重试");
		}
	}

	private void update(Run run, JagexCharacterResult update)
	{
		if (pending == run && !run.stopping)
		{
			results.apply(update);
			refresh("正在查询");
		}
	}

	private void finished(Run run)
	{
		if (pending != run)
		{
			return;
		}
		pending = null;
		run.cancel = null;
		results.stopPending(run.stopping ? "已停止" : "未完成");
		refresh(run.clearing ? "等待输入" : run.stopping ? "已停止" : "查询完成");
	}

	private void stopQuery()
	{
		Run run = pending;
		if (run == null || run.stopping)
		{
			return;
		}
		run.stopping = true;
		results.stopPending("已停止");
		refresh("正在停止");
		if (run.cancel != null)
		{
			run.cancel.run();
		}
	}

	void clear()
	{
		if (pending != null)
		{
			pending.clearing = true;
			stopQuery();
		}
		input.setText("");
		results.reset(Collections.emptyList());
		resultFilter.setSelectedItem(ALL_RESULTS);
		refresh(pending == null ? "等待输入" : "正在停止");
	}

	private void refresh(String message)
	{
		boolean busy = pending != null;
		input.setEditable(!busy);
		start.setEnabled(!busy);
		stop.setEnabled(busy && !pending.stopping);
		refreshFilterOptions();
		progress.setMaximum(Math.max(1, results.getRowCount()));
		progress.setValue(results.completedCount());
		progress.setString(results.completedCount() + " / " + results.getRowCount());
		summary.setText(message + (results.invalidCount() == 0 ? "" : "    格式错误 " + results.invalidCount()));
	}

	private void refreshFilterOptions()
	{
		String selected = (String) resultFilter.getSelectedItem();
		if (selected == null)
		{
			selected = ALL_RESULTS;
		}
		Set<String> options = new LinkedHashSet<>();
		options.add(ALL_RESULTS);
		for (int row = 0; row < results.getRowCount(); row++)
		{
			options.add(results.getValueAt(row, RESULT_COLUMN));
		}
		// Keep a chosen result available even while no current row matches it.
		options.add(selected);
		boolean same = resultFilter.getItemCount() == options.size();
		int index = 0;
		for (String option : options)
		{
			same &= index < resultFilter.getItemCount() && option.equals(resultFilter.getItemAt(index));
			index++;
		}
		if (!same)
		{
			refreshingFilter = true;
			try
			{
				resultFilter.removeAllItems();
				for (String option : options)
				{
					resultFilter.addItem(option);
				}
				resultFilter.setSelectedItem(selected);
			}
			finally
			{
				refreshingFilter = false;
			}
		}
		applyFilter();
	}

	private void applyFilter()
	{
		String selected = (String) resultFilter.getSelectedItem();
		sorter.setRowFilter(selected == null || ALL_RESULTS.equals(selected) ? null
			: new RowFilter<JagexCharacterResultTableModel, Integer>()
			{
				@Override
				public boolean include(Entry<? extends JagexCharacterResultTableModel, ? extends Integer> entry)
				{
					return selected.equals(entry.getStringValue(RESULT_COLUMN));
				}
			});
		filterCount.setText("显示 " + table.getRowCount() + " / " + results.getRowCount());
		copy.setEnabled(table.getRowCount() != 0);
	}

	String visibleResultsText()
	{
		StringJoiner lines = new StringJoiner(System.lineSeparator());
		for (int row = 0; row < table.getRowCount(); row++)
		{
			lines.add(results.exportRow(table.convertRowIndexToModel(row)));
		}
		return lines.toString();
	}

	private void copyResults()
	{
		try
		{
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(visibleResultsText()), null);
			summary.setText("已复制 " + table.getRowCount() + " 条结果");
		}
		catch (IllegalStateException | SecurityException ex)
		{
			summary.setText("剪贴板不可用，请重试");
		}
	}

	@FunctionalInterface
	interface BatchStarter
	{
		Runnable start(List<JagexCharacterInput> entries, Consumer<JagexCharacterResult> updates, Runnable onFinished);
	}

	private static final class Run
	{
		private Runnable cancel;
		private boolean stopping;
		private boolean clearing;
	}

	private static final class ResultRenderer extends DefaultTableCellRenderer
	{
		private ResultRenderer()
		{
			putClientProperty("html.disable", Boolean.TRUE);
		}

		@Override
		public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focused,
			int row, int column)
		{
			super.getTableCellRendererComponent(table, value, selected, focused, row, column);
			setHorizontalAlignment(column == 3 ? SwingConstants.CENTER : SwingConstants.LEADING);
			setToolTipText(column == RESULT_COLUMN && value != null ? value.toString() : null);
			if (!selected)
			{
				setForeground(column == RESULT_COLUMN ? colorFor(value.toString(), table.getForeground()) : table.getForeground());
			}
			return this;
		}

		private static Color colorFor(String status, Color normal)
		{
			if (status.contains("封停") || status.contains("受限") || status.contains("失败") || status.contains("超时") || status.equals("格式错误"))
			{
				return ColorScheme.PROGRESS_ERROR_COLOR;
			}
			if (status.contains("成功") || status.equals("正常"))
			{
				return ColorScheme.PROGRESS_COMPLETE_COLOR;
			}
			if (status.contains("查询") || status.contains("登录") || status.contains("退出") || status.contains("限流"))
			{
				return ColorScheme.PROGRESS_INPROGRESS_COLOR;
			}
			return normal;
		}
	}
}
