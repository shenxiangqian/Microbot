package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JagexCharacterLookupPanelTest
{
	private final List<MockRun> requests = new ArrayList<>();
	private JagexCharacterLookupPanel panel;
	private JTextArea input;
	private JButton start;
	private JButton stop;
	private JTable table;
	private JComboBox<?> filter;
	private JButton copy;
	private JProgressBar progress;

	@Before
	public void createPanel() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			panel = new JagexCharacterLookupPanel((entries, updates, finish) ->
			{
				MockRun run = new MockRun(entries, updates, finish);
				requests.add(run);
				return () -> run.cancelled.set(true);
			});
			bind();
			input.setText("甲----sample-session-a----1\n乙----sample-session-b----2");
		});
	}

	private void bind()
	{
		input = find(panel, JTextArea.class, null);
		start = find(panel, JButton.class, "开始查询");
		stop = find(panel, JButton.class, "停止");
		table = find(panel, JTable.class, null);
		filter = find(panel, JComboBox.class, null);
		copy = find(panel, JButton.class, "复制结果");
		progress = find(panel, JProgressBar.class, null);
	}

	@Test
	public void retainsCredentialsForLoginAndExportsFourDisplayColumns() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			start.doClick(0);
			assertEquals("sample-session-a", requests.get(0).entries.get(0).sessionId);
			assertEquals("1", requests.get(0).entries.get(0).characterId);
			assertTrue(input.getText().contains("sample-session-a"));
			assertFalse(input.isEditable());
			assertFalse(start.isEnabled());
			requests.get(0).updates.accept(new JagexCharacterResult(1, "Second Character", "封停", 14, true));
			requests.get(0).updates.accept(new JagexCharacterResult(0, "First Character", "正常", 0, true));
			requests.get(0).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals("0", table.getValueAt(0, 3));
			assertEquals("14", table.getValueAt(1, 3));
			assertTrue(start.isEnabled());
			assertTrue(input.isEditable());
			assertFalse(stop.isEnabled());
			String copied = ((JagexCharacterResultTableModel) table.getModel()).exportText();
			assertEquals("甲----First Character----正常----0" + System.lineSeparator() + "乙----Second Character----封停----14", copied);
			assertEquals(copied, panel.visibleResultsText());
			assertFalse(copied.contains("sample-session"));
		});
	}

	@Test
	public void stopKeepsInputLockedUntilCleanupAndIgnoresOldCallbacksAfterRestart() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			start.doClick(0);
			stop.doClick(0);
			assertTrue(requests.get(0).cancelled.get());
			assertFalse(start.isEnabled());
			assertFalse(input.isEditable());
			assertEquals("已停止", table.getValueAt(0, 2));
			requests.get(0).updates.accept(new JagexCharacterResult(0, "迟到结果", 14, true));
			requests.get(0).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals("—", table.getValueAt(0, 3));
			assertTrue(start.isEnabled());
			start.doClick(0);
			requests.get(0).updates.accept(new JagexCharacterResult(0, "旧结果", 7, true));
			requests.get(0).finish.run();
			requests.get(1).updates.accept(new JagexCharacterResult(0, "First Character", "正常", 0, true));
			requests.get(1).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals("正常", table.getValueAt(0, 2));
			assertEquals("First Character", table.getValueAt(0, 1));
			assertEquals("0", table.getValueAt(0, 3));
			assertTrue(start.isEnabled());
		});
	}

	@Test
	public void synchronousFinishIsNotLostBeforeCancellationHandleReturns() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			panel = new JagexCharacterLookupPanel((entries, updates, finish) ->
			{
				updates.accept(new JagexCharacterResult(0, "查询失败", null, true));
				finish.run();
				return () -> { };
			});
			bind();
			input.setText("甲----sample-session----1");
			start.doClick(0);
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals("查询失败", table.getValueAt(0, 2));
			assertTrue(start.isEnabled());
			assertFalse(stop.isEnabled());
		});
	}

	@Test
	public void malformedRowsAreNotSubmittedWhenThereAreNoValidRows() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			input.setText("原文----sample-session----extra----1\n乙----0");
			start.doClick(0);
			assertTrue(requests.isEmpty());
			assertEquals(2, table.getRowCount());
			assertEquals("第 1 行", table.getValueAt(0, 0));
			assertEquals("格式错误", table.getValueAt(0, 2));
			assertFalse(((JagexCharacterResultTableModel) table.getModel()).exportText().contains("sample-session"));
		});
	}

	@Test
	public void clearCancelsAndRemovesInputWhileAwaitingCleanup() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			start.doClick(0);
			panel.clear();
			assertTrue(requests.get(0).cancelled.get());
			assertTrue(input.getText().isEmpty());
			assertEquals(0, table.getRowCount());
			assertFalse(start.isEnabled());
			requests.get(0).updates.accept(new JagexCharacterResult(0, "迟到结果", 14, true));
			requests.get(0).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals(0, table.getRowCount());
			assertTrue(start.isEnabled());
			assertTrue(input.isEditable());
		});
	}

	@Test
	public void resultFilterTracksUpdatesWithoutChangingProgressOrRowIdentity() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			input.setText("相同账号----sample-a----1\n相同账号----sample-b----2\n相同账号----sample-c----3");
			start.doClick(0);
			MockRun run = requests.get(0);
			run.updates.accept(new JagexCharacterResult(0, "First Character", "正常", 9, true));
			run.updates.accept(new JagexCharacterResult(1, "Second Character", "封停", 14, true));
			run.updates.accept(new JagexCharacterResult(2, "Third Character", "登录中", 10, false));
		});
		SwingUtilities.invokeAndWait(() ->
		{
			filter.setSelectedItem("正常");
			assertEquals(1, table.getRowCount());
			assertEquals("First Character", table.getValueAt(0, 1));
			assertEquals(3, table.getModel().getRowCount());
			assertEquals(3, progress.getMaximum());
			assertEquals(2, progress.getValue());
			assertEquals("显示 1 / 3", countLabel(panel).getText());
			assertFalse(requests.get(0).cancelled.get());
			requests.get(0).updates.accept(new JagexCharacterResult(2, "正常", 9, true));
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals(2, table.getRowCount());
			assertEquals("Third Character", table.getValueAt(1, 1));
			assertEquals("9", table.getValueAt(1, 3));
			assertEquals(3, progress.getValue());
			assertEquals("显示 2 / 3", countLabel(panel).getText());
			assertEquals("相同账号----First Character----正常----9" + System.lineSeparator()
				+ "相同账号----Third Character----正常----9", panel.visibleResultsText());
			assertEquals(1, requests.size());
			requests.get(0).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertTrue(start.isEnabled());
			assertEquals("正常", filter.getSelectedItem());
			assertEquals(2, table.getRowCount());
			filter.setSelectedItem("全部");
			assertEquals(3, table.getRowCount());
			assertEquals("Second Character", table.getValueAt(1, 1));
			filter.setSelectedItem("封停");
			assertEquals(1, table.getRowCount());
			assertEquals("Second Character", table.getValueAt(0, 1));
			assertEquals("封停", table.getValueAt(0, 2));
			assertEquals("14", table.getValueAt(0, 3));
			assertEquals("相同账号----Second Character----封停----14", panel.visibleResultsText());
			assertEquals("显示 1 / 3", countLabel(panel).getText());
			assertTrue(copy.isEnabled());
			assertEquals(3, progress.getValue());
		});
	}

	@Test
	public void emptyFilterKeepsSelectionAndDisablesCopyUntilMatchesReturn() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			start.doClick(0);
			requests.get(0).updates.accept(new JagexCharacterResult(0, "First Character", "登录中", 10, false));
		});
		SwingUtilities.invokeAndWait(() ->
		{
			filter.setSelectedItem("登录中");
			assertEquals(1, table.getRowCount());
			requests.get(0).updates.accept(new JagexCharacterResult(0, "正常", 9, true));
		});
		SwingUtilities.invokeAndWait(() ->
		{
			assertEquals("登录中", filter.getSelectedItem());
			assertEquals(0, table.getRowCount());
			assertEquals("显示 0 / 2", countLabel(panel).getText());
			assertEquals("", panel.visibleResultsText());
			assertFalse(copy.isEnabled());
			Set<Object> options = new HashSet<>();
			for (int i = 0; i < filter.getItemCount(); i++)
			{
				assertTrue(options.add(filter.getItemAt(i)));
			}
			filter.setSelectedItem("全部");
			assertEquals(2, table.getRowCount());
			assertTrue(copy.isEnabled());
			assertEquals(1, progress.getValue());
			panel.clear();
			assertEquals("全部", filter.getSelectedItem());
			assertEquals("显示 0 / 0", countLabel(panel).getText());
		});
	}

	@Test
	public void filteringMatchesWholeResultAndExportsOnlyVisibleRows() throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			start.doClick(0);
			requests.get(0).updates.accept(new JagexCharacterResult(0, "First Character", "查询失败.*", null, true));
			requests.get(0).updates.accept(new JagexCharacterResult(1, "Second Character", "查询失败.* 附加信息", null, true));
			requests.get(0).finish.run();
		});
		SwingUtilities.invokeAndWait(() ->
		{
			filter.setSelectedItem("查询失败.*");
			assertEquals(1, table.getRowCount());
			assertEquals("甲----First Character----查询失败.*----—", panel.visibleResultsText());
			assertFalse(panel.visibleResultsText().contains("Second Character"));
			filter.setSelectedItem("全部");
			assertEquals(2, table.getRowCount());
			assertTrue(panel.visibleResultsText().contains("乙----Second Character"));
		});
	}

	private static JLabel countLabel(Container parent)
	{
		for (Component child : parent.getComponents())
		{
			if (child instanceof JLabel && "筛选计数".equals(child.getAccessibleContext().getAccessibleName()))
			{
				return (JLabel) child;
			}
			if (child instanceof Container)
			{
				JLabel match = countLabel((Container) child);
				if (match != null)
				{
					return match;
				}
			}
		}
		return null;
	}

	private static final class MockRun
	{
		private final List<JagexCharacterInput> entries;
		private final Consumer<JagexCharacterResult> updates;
		private final Runnable finish;
		private final AtomicBoolean cancelled = new AtomicBoolean();

		private MockRun(List<JagexCharacterInput> entries, Consumer<JagexCharacterResult> updates, Runnable finish)
		{
			this.entries = entries;
			this.updates = updates;
			this.finish = finish;
		}
	}

	private static <T extends Component> T find(Container parent, Class<T> type, String label)
	{
		for (Component child : parent.getComponents())
		{
			if (type.isInstance(child) && (label == null || label.equals(((JButton) child).getText())))
			{
				return type.cast(child);
			}
			if (child instanceof Container)
			{
				T nested = find((Container) child, type, label);
				if (nested != null)
				{
					return nested;
				}
			}
		}
		return null;
	}
}
