/*
 * Copyright (c) 2026, Microbot
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.minimaltoolbar;

import com.google.common.html.HtmlEscapers;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.ClientTheme;
import net.runelite.client.ui.ColorScheme;

final class ExternalScriptSelectionDialog extends JDialog
{
	private static final int DIALOG_WIDTH = 640;
	private static final int DIALOG_HEIGHT = 420;
	private static final int LIST_WIDTH = 325;
	private static final int LIST_CELL_WIDTH = 295;

	private final List<ExternalScriptListEntry> entries;
	private final DefaultListModel<ExternalScriptListEntry> listModel =
		new DefaultListModel<>();
	private final JList<ExternalScriptListEntry> scriptList =
		new JList<>(listModel);
	private final JTextField searchField = new JTextField();
	private final JEditorPane details = new JEditorPane();
	private final JButton startButton = new JButton("启动");
	private Plugin selectedPlugin;

	private ExternalScriptSelectionDialog(
		Frame owner,
		List<ExternalScriptListEntry> entries)
	{
		super(owner, "选择外部脚本", true);
		this.entries = entries;
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		setMinimumSize(new Dimension(640, 420));
		setSize(DIALOG_WIDTH, DIALOG_HEIGHT);
		setLayout(new BorderLayout(8, 8));
		getRootPane().setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
		getContentPane().setBackground(ClientTheme.sidebarColor());

		add(createSearchPanel(), BorderLayout.NORTH);
		add(createContentPanel(), BorderLayout.CENTER);
		add(createButtonPanel(), BorderLayout.SOUTH);
		getRootPane().setDefaultButton(startButton);

		refreshList();
		setLocationRelativeTo(owner);
	}

	static Plugin showDialog(
		Frame owner,
		List<ExternalScriptListEntry> entries)
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			throw new IllegalStateException(
				"External script dialog must open on the EDT");
		}
		ExternalScriptSelectionDialog dialog =
			new ExternalScriptSelectionDialog(owner, entries);
		dialog.setVisible(true);
		return dialog.selectedPlugin;
	}

	private JPanel createSearchPanel()
	{
		JPanel panel = new JPanel(new BorderLayout(8, 0));
		panel.setOpaque(false);
		panel.add(new JLabel("搜索："), BorderLayout.WEST);
		searchField.setToolTipText("按名称、作者、标签、版本或类名搜索");
		searchField.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent event)
			{
				refreshList();
			}

			@Override
			public void removeUpdate(DocumentEvent event)
			{
				refreshList();
			}

			@Override
			public void changedUpdate(DocumentEvent event)
			{
				refreshList();
			}
		});
		panel.add(searchField, BorderLayout.CENTER);
		return panel;
	}

	private JSplitPane createContentPanel()
	{
		scriptList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		scriptList.setCellRenderer(new ScriptListRenderer());
		scriptList.setFixedCellWidth(LIST_CELL_WIDTH);
		scriptList.setFixedCellHeight(62);
		scriptList.addListSelectionListener(event ->
		{
			if (!event.getValueIsAdjusting())
			{
				updateSelection(scriptList.getSelectedValue());
			}
		});
		scriptList.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent event)
			{
				if (event.getButton() != MouseEvent.BUTTON1
					|| event.getClickCount() != 2)
				{
					return;
				}

				int index = scriptList.locationToIndex(event.getPoint());
				if (index < 0)
				{
					return;
				}
				Rectangle cellBounds = scriptList.getCellBounds(index, index);
				if (cellBounds == null || !cellBounds.contains(event.getPoint()))
				{
					return;
				}

				scriptList.setSelectedIndex(index);
				if (startButton.isEnabled())
				{
					startButton.doClick();
				}
			}
		});

		JScrollPane listScroll = new JScrollPane(scriptList);
		listScroll.setPreferredSize(new Dimension(LIST_WIDTH, 0));
		listScroll.setMinimumSize(new Dimension(LIST_WIDTH, 0));

		details.setEditable(false);
		details.setContentType("text/html");
		details.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		details.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		details.setText(emptyDetails());
		JScrollPane detailsScroll = new JScrollPane(details);
		detailsScroll.setMinimumSize(new Dimension(190, 0));

		JSplitPane splitPane = new JSplitPane(
			JSplitPane.HORIZONTAL_SPLIT,
			listScroll,
			detailsScroll);
		splitPane.setResizeWeight(0.44);
		splitPane.setDividerLocation(LIST_WIDTH);
		return splitPane;
	}

	private JPanel createButtonPanel()
	{
		JPanel panel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
		panel.setOpaque(false);
		JButton cancelButton = new JButton("取消");
		cancelButton.addActionListener(event -> dispose());
		startButton.setEnabled(false);
		startButton.addActionListener(event ->
		{
			ExternalScriptListEntry selected = scriptList.getSelectedValue();
			if (selected != null)
			{
				selectedPlugin = selected.getPlugin();
				dispose();
			}
		});
		panel.add(cancelButton);
		panel.add(startButton);
		addWindowListener(new WindowAdapter()
		{
			@Override
			public void windowOpened(WindowEvent event)
			{
				searchField.requestFocusInWindow();
			}
		});
		return panel;
	}

	private void refreshList()
	{
		ExternalScriptListEntry selected = scriptList.getSelectedValue();
		listModel.clear();
		for (ExternalScriptListEntry entry : entries)
		{
			if (entry.matches(searchField.getText()))
			{
				listModel.addElement(entry);
			}
		}
		if (selected != null && selected.matches(searchField.getText()))
		{
			scriptList.setSelectedValue(selected, true);
		}
		else
		{
			updateSelection(null);
		}
	}

	private void updateSelection(ExternalScriptListEntry entry)
	{
		startButton.setEnabled(entry != null && !entry.isActive());
		details.setText(entry == null ? emptyDetails() : detailsHtml(entry));
		details.setCaretPosition(0);
	}

	private static String detailsHtml(ExternalScriptListEntry entry)
	{
		String description = entry.getDescription().isEmpty()
			? "未提供描述"
			: entry.getDescription();
		return "<html><body style='font-family:sans-serif;font-size:12px;color:#dddddd'>"
			+ "<h2 style='font-size:15px;margin-top:0;margin-bottom:8px'>"
			+ escape(entry.getName()) + "</h2>"
			+ "<p style='font-size:12px;margin:4px 0'>"
			+ escape(description) + "</p>"
			+ tableRow("版本", entry.getInstalledVersion())
			+ tableRow("作者", entry.getAuthors())
			+ tableRow("标签", entry.getTags())
			+ tableRow("内部名称", entry.getInternalName())
			+ tableRow("Java 类", entry.getClassName())
			+ tableRow("配置界面", entry.hasConfiguration() ? "有" : "无")
			+ "</body></html>";
	}

	private static String tableRow(String label, String value)
	{
		String displayed = value == null || value.isEmpty() ? "—" : value;
		return "<p style='font-size:12px;margin:4px 0'><b>"
			+ escape(label) + "：</b>" + escape(displayed) + "</p>";
	}

	private static String emptyDetails()
	{
		return "<html><body style='font-family:sans-serif;font-size:12px;color:#aaaaaa'>"
			+ "<h3 style='font-size:14px;margin-top:0;margin-bottom:8px'>选择一个脚本</h3>"
			+ "<p style='font-size:12px;margin:4px 0'>"
			+ "这里会显示脚本的版本、作者、标签和配置支持情况。</p>"
			+ "</body></html>";
	}

	private static String escape(String value)
	{
		return HtmlEscapers.htmlEscaper().escape(value == null ? "" : value);
	}

	private static final class ScriptListRenderer
		extends DefaultListCellRenderer
	{
		@Override
		public Component getListCellRendererComponent(
			JList<?> list,
			Object value,
			int index,
			boolean selected,
			boolean focused)
		{
			JLabel label = (JLabel) super.getListCellRendererComponent(
				list,
				value,
				index,
				selected,
				focused);
			ExternalScriptListEntry entry = (ExternalScriptListEntry) value;
			String description = entry.getDescription();
			if (description.length() > 80)
			{
				description = description.substring(0, 77) + "...";
			}
			label.setText("<html><b>" + escape(entry.getName()) + "</b>"
				+ " <font color='#aaaaaa'>v"
				+ escape(entry.getInstalledVersion()) + "</font><br>"
				+ "<font color='#bbbbbb'>" + escape(description) + "</font></html>");
			label.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
			return label;
		}
	}
}
