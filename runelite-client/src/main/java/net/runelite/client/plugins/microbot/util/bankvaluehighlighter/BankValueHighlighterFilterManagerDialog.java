/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.microbot.util.bankvaluehighlighter;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;

class BankValueHighlighterFilterManagerDialog extends JDialog
{
	private final DefaultListModel<BankValueHighlighterFilteredItem> listModel = new DefaultListModel<>();
	private final JList<BankValueHighlighterFilteredItem> itemList = new JList<>(listModel);
	private final JTextField input = new JTextField();
	private final JButton addButton = new JButton("添加");
	private final JLabel status = new JLabel(" ", SwingConstants.LEFT);
	private final Consumer<String> onResolve;
	private final Consumer<List<BankValueHighlighterFilteredItem>> onSave;

	BankValueHighlighterFilterManagerDialog(Window owner,
		List<BankValueHighlighterFilteredItem> items, Consumer<String> onResolve,
		Consumer<List<BankValueHighlighterFilteredItem>> onSave)
	{
		super(owner, "管理过滤物品", Dialog.ModalityType.MODELESS);
		this.onResolve = onResolve;
		this.onSave = onSave;
		items.forEach(listModel::addElement);
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		setContentPane(buildContent());
		setMinimumSize(new Dimension(480, 360));
		setSize(new Dimension(520, 430));
		setLocationRelativeTo(owner);
	}

	private JPanel buildContent()
	{
		final JPanel content = new JPanel(new BorderLayout(8, 8));
		content.setBorder(new EmptyBorder(10, 10, 10, 10));

		final JPanel addPanel = new JPanel(new BorderLayout(6, 4));
		addPanel.add(new JLabel("精确物品名称或 ID："), BorderLayout.NORTH);
		addPanel.add(input, BorderLayout.CENTER);
		addPanel.add(addButton, BorderLayout.EAST);
		addPanel.add(status, BorderLayout.SOUTH);
		content.add(addPanel, BorderLayout.NORTH);

		itemList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
		itemList.setVisibleRowCount(10);
		final JScrollPane scrollPane = new JScrollPane(itemList);
		scrollPane.setBorder(BorderFactory.createTitledBorder(
			BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR), "已过滤物品"));
		content.add(scrollPane, BorderLayout.CENTER);

		final JButton remove = new JButton("移除所选");
		remove.addActionListener(event -> removeSelected());
		final JButton save = new JButton("保存");
		save.addActionListener(event ->
		{
			onSave.accept(items());
			dispose();
		});
		final JButton cancel = new JButton("取消");
		cancel.addActionListener(event -> dispose());
		final JPanel commands = new JPanel();
		commands.add(remove);
		commands.add(save);
		commands.add(cancel);
		content.add(commands, BorderLayout.SOUTH);

		addButton.addActionListener(event -> requestAdd());
		input.addActionListener(event -> requestAdd());
		return content;
	}

	private void requestAdd()
	{
		final String value = input.getText().trim();
		if (value.isEmpty())
		{
			showError("请输入物品名称或 ID。");
			return;
		}
		input.setEnabled(false);
		addButton.setEnabled(false);
		status.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		status.setText("正在校验...");
		onResolve.accept(value);
	}

	void completeAdd(BankValueHighlighterFilterResolver.Resolution resolution)
	{
		input.setEnabled(true);
		addButton.setEnabled(true);
		if (!resolution.isSuccess())
		{
			showError(resolution.getError());
			input.requestFocusInWindow();
			return;
		}
		final BankValueHighlighterFilteredItem item = resolution.getItem();
		if (contains(item.getCanonicalId()))
		{
			showError("该物品已经在过滤列表中。");
			return;
		}
		listModel.addElement(item);
		input.setText("");
		status.setForeground(ColorScheme.BRAND_ORANGE);
		status.setText("已添加：" + item.format());
		input.requestFocusInWindow();
	}

	private void showError(String message)
	{
		status.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
		status.setText(message);
	}

	private boolean contains(int canonicalId)
	{
		for (int index = 0; index < listModel.size(); index++)
		{
			if (listModel.get(index).getCanonicalId() == canonicalId)
			{
				return true;
			}
		}
		return false;
	}

	private void removeSelected()
	{
		final int[] selected = itemList.getSelectedIndices();
		for (int index = selected.length - 1; index >= 0; index--)
		{
			listModel.remove(selected[index]);
		}
		status.setText(" ");
	}

	private List<BankValueHighlighterFilteredItem> items()
	{
		final List<BankValueHighlighterFilteredItem> items = new ArrayList<>();
		for (int index = 0; index < listModel.size(); index++)
		{
			items.add(listModel.get(index));
		}
		return items;
	}
}
