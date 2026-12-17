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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.QuantityFormatter;

class BankValueHighlighterDialog extends JDialog
{
	private final List<CandidateRow> rows = new ArrayList<>();
	private final JPanel rowsPanel = new JPanel();
	private final JTextField searchField = new JTextField();
	private final JLabel selectionLabel = new JLabel();
	private final Consumer<Set<Integer>> onSave;
	private final Runnable onRefresh;

	BankValueHighlighterDialog(Window owner, ItemManager itemManager,
		List<BankValueHighlighterCandidate> candidates, Consumer<Set<Integer>> onSave, Runnable onRefresh)
	{
		super(owner, "选择过滤物品", Dialog.ModalityType.MODELESS);
		this.onSave = onSave;
		this.onRefresh = onRefresh;
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		setContentPane(buildContent(itemManager, candidates));
		setMinimumSize(new Dimension(520, 420));
		setSize(new Dimension(560, 500));
		setLocationRelativeTo(owner);
	}

	private JPanel buildContent(ItemManager itemManager, List<BankValueHighlighterCandidate> candidates)
	{
		final JPanel content = new JPanel(new BorderLayout(8, 8));
		content.setBorder(new EmptyBorder(10, 10, 10, 10));

		final JPanel search = new JPanel(new BorderLayout(6, 0));
		search.add(new JLabel("搜索："), BorderLayout.WEST);
		search.add(searchField, BorderLayout.CENTER);
		content.add(search, BorderLayout.NORTH);

		rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
		for (BankValueHighlighterCandidate candidate : candidates)
		{
			final CandidateRow row = new CandidateRow(itemManager, candidate);
			rows.add(row);
			rowsPanel.add(row.panel);
			row.selected.addActionListener(event -> updateSelectionCount());
		}
		final JScrollPane scrollPane = new JScrollPane(rowsPanel);
		scrollPane.setBorder(BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR));
		content.add(scrollPane, BorderLayout.CENTER);

		final JButton selectVisible = new JButton("选择当前结果");
		selectVisible.addActionListener(event -> setVisibleSelection(true));
		final JButton clearVisible = new JButton("清除当前结果");
		clearVisible.addActionListener(event -> setVisibleSelection(false));
		final JButton refresh = new JButton("刷新");
		refresh.addActionListener(event ->
		{
			dispose();
			onRefresh.run();
		});

		final JPanel tools = new JPanel();
		tools.add(selectVisible);
		tools.add(clearVisible);
		tools.add(refresh);

		final JButton save = new JButton("保存");
		save.addActionListener(event ->
		{
			onSave.accept(selectedIds());
			dispose();
		});
		final JButton cancel = new JButton("取消");
		cancel.addActionListener(event -> dispose());
		final JPanel commands = new JPanel();
		commands.add(save);
		commands.add(cancel);

		final JPanel bottom = new JPanel(new BorderLayout());
		bottom.add(selectionLabel, BorderLayout.NORTH);
		bottom.add(tools, BorderLayout.CENTER);
		bottom.add(commands, BorderLayout.SOUTH);
		content.add(bottom, BorderLayout.SOUTH);

		searchField.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent event)
			{
				filterRows();
			}

			@Override
			public void removeUpdate(DocumentEvent event)
			{
				filterRows();
			}

			@Override
			public void changedUpdate(DocumentEvent event)
			{
				filterRows();
			}
		});
		updateSelectionCount();
		SwingUtilities.invokeLater(searchField::requestFocusInWindow);
		return content;
	}

	private void filterRows()
	{
		final String search = searchField.getText().trim().toLowerCase(Locale.ROOT);
		for (CandidateRow row : rows)
		{
			row.panel.setVisible(search.isEmpty() || row.searchText.contains(search));
		}
		rowsPanel.revalidate();
		rowsPanel.repaint();
	}

	private void setVisibleSelection(boolean selected)
	{
		for (CandidateRow row : rows)
		{
			if (row.panel.isVisible())
			{
				row.selected.setSelected(selected);
			}
		}
		updateSelectionCount();
	}

	private Set<Integer> selectedIds()
	{
		final Set<Integer> selected = new HashSet<>();
		for (CandidateRow row : rows)
		{
			if (row.selected.isSelected())
			{
				selected.add(row.itemId);
			}
		}
		return selected;
	}

	private void updateSelectionCount()
	{
		selectionLabel.setText("已选择 " + selectedIds().size() + " / " + rows.size() + " 项");
	}

	private static final class CandidateRow
	{
		private final int itemId;
		private final JPanel panel = new JPanel(new BorderLayout(8, 0));
		private final JCheckBox selected = new JCheckBox();
		private final String searchText;

		private CandidateRow(ItemManager itemManager, BankValueHighlighterCandidate candidate)
		{
			itemId = candidate.getCanonicalId();
			selected.setSelected(false);
			final JLabel icon = new JLabel();
			itemManager.getImage(candidate.getDisplayItemId()).addTo(icon);
			panel.add(icon, BorderLayout.WEST);

			final JPanel labels = new JPanel();
			labels.setLayout(new BoxLayout(labels, BoxLayout.Y_AXIS));
			labels.add(new JLabel(candidate.getName()));
			labels.add(new JLabel(candidate.getSource() + "  x" + candidate.getQuantity() + "  "
				+ QuantityFormatter.quantityToStackSize(candidate.getStackValue()) + " GP"));
			panel.add(labels, BorderLayout.CENTER);
			panel.add(selected, BorderLayout.EAST);
			panel.setBorder(new EmptyBorder(5, 6, 5, 6));
			panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
			searchText = (candidate.getName() + " " + candidate.getCanonicalId() + " "
				+ candidate.getSource()).toLowerCase(Locale.ROOT);
		}
	}
}
