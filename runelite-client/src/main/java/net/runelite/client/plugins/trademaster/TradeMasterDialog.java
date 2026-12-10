/*
 * Copyright (c) 2026
 * All rights reserved.
 */
package net.runelite.client.plugins.trademaster;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.QuantityFormatter;

class TradeMasterDialog extends JDialog
{
	private static final int OWNER_GAP = 8;

	private final Window owner;
	private final IntConsumer onSubmit;
	private final Runnable onClose;
	private final JTextField worldField = new JTextField(7);
	private final IntConsumer onThresholdChanged;
	private final Consumer<Boolean> onAutoTradeChanged;
	private final JButton hopButton = new JButton("换线");
	private final JTextField thresholdField = new JTextField(10);
	private final JCheckBox autoTradeBox = new JCheckBox("自动交易");
	private final JLabel tradeStatusLabel = new JLabel("自动交易：关闭");
	private final JLabel bankValueLabel = new JLabel("银行总价值：--", SwingConstants.LEFT);
	private final JLabel statusLabel = new JLabel("输入世界编号后回车或点击换线。", SwingConstants.LEFT);
	private boolean submissionEnabled = true;
	private boolean tradeBusy;

	TradeMasterDialog(Window owner, int threshold, IntConsumer onSubmit,
		IntConsumer onThresholdChanged, Consumer<Boolean> onAutoTradeChanged, Runnable onClose)
	{
		super((Window) null, "自动交易大师 · Trade Master", Dialog.ModalityType.MODELESS);
		this.owner = owner;
		this.onSubmit = onSubmit;
		this.onClose = onClose;
		this.onThresholdChanged = onThresholdChanged;
		this.onAutoTradeChanged = onAutoTradeChanged;
		thresholdField.setText(Integer.toString(threshold));

		setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
		setAlwaysOnTop(true);
		setResizable(false);
		setContentPane(buildContent());
		getRootPane().setDefaultButton(hopButton);
		addWindowListener(new WindowAdapter()
		{
			@Override
			public void windowClosing(WindowEvent event)
			{
				onClose.run();
			}
		});
		pack();
	}

	private JPanel buildContent()
	{
		final JPanel content = new JPanel(new BorderLayout(8, 8));
		content.setBorder(new EmptyBorder(10, 10, 10, 10));

		final JLabel worldLabel = new JLabel("世界：");
		final JPanel inputRow = new JPanel(new BorderLayout(6, 0));
		inputRow.add(worldLabel, BorderLayout.WEST);
		inputRow.add(worldField, BorderLayout.CENTER);
		inputRow.add(hopButton, BorderLayout.EAST);

		bankValueLabel.setForeground(ColorScheme.BRAND_ORANGE);
		statusLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		statusLabel.setPreferredSize(new Dimension(360, statusLabel.getPreferredSize().height));

		final JButton applyThreshold = new JButton("应用");
		final JPanel thresholdRow = new JPanel(new BorderLayout(6, 0));
		thresholdRow.add(new JLabel("银行价值阈值（GP）："), BorderLayout.WEST);
		thresholdRow.add(thresholdField, BorderLayout.CENTER);
		thresholdRow.add(applyThreshold, BorderLayout.EAST);
		final JPanel tradeRow = new JPanel(new BorderLayout(6, 0));
		tradeRow.add(autoTradeBox, BorderLayout.WEST);
		tradeRow.add(tradeStatusLabel, BorderLayout.CENTER);
		final JPanel controls = new JPanel(new GridLayout(2, 1, 0, 6));
		controls.add(tradeRow);
		controls.add(thresholdRow);

		final JPanel information = new JPanel(new GridLayout(2, 1, 0, 2));
		information.add(bankValueLabel);
		information.add(statusLabel);

		content.add(inputRow, BorderLayout.NORTH);
		content.add(controls, BorderLayout.CENTER);
		content.add(information, BorderLayout.SOUTH);

		worldField.addActionListener(event -> submit());
		hopButton.addActionListener(event -> submit());
		thresholdField.addActionListener(event -> applyThreshold());
		applyThreshold.addActionListener(event -> applyThreshold());
		autoTradeBox.addActionListener(event -> onAutoTradeChanged.accept(autoTradeBox.isSelected()));
		return content;
	}

	private void applyThreshold()
	{
		try
		{
			final int threshold = Integer.parseInt(thresholdField.getText().trim());
			if (threshold < 0)
			{
				throw new NumberFormatException();
			}
			onThresholdChanged.accept(threshold);
			thresholdField.setToolTipText("已保存：" + threshold + " GP");
		}
		catch (NumberFormatException ex)
		{
			JOptionPane.showMessageDialog(this, "请输入 0 到 2147483647 之间的整数。",
				"银行价值阈值", JOptionPane.ERROR_MESSAGE);
			thresholdField.requestFocusInWindow();
			thresholdField.selectAll();
		}
	}

	void updateThreshold(int threshold)
	{
		thresholdField.setText(Integer.toString(threshold));
	}

	void updateTradeStatus(String message, boolean busy)
	{
		tradeStatusLabel.setText(message);
		tradeBusy = busy;
		updateHopControls();
	}

	void showNextToOwner()
	{
		placeNextToOwner();
		setVisible(true);
		setAlwaysOnTop(true);
		toFront();
		SwingUtilities.invokeLater(worldField::requestFocusInWindow);
	}

	private void submit()
	{
		if (!submissionEnabled || tradeBusy)
		{
			return;
		}
		final String input = worldField.getText().trim();
		final int worldId;
		try
		{
			worldId = Integer.parseInt(input);
			if (worldId <= 0)
			{
				throw new NumberFormatException();
			}
		}
		catch (NumberFormatException ex)
		{
			showError("请输入有效的世界编号。");
			worldField.selectAll();
			return;
		}

		setSubmissionEnabled(false);
		setStatus("正在查询世界 " + worldId + "…", false);
		onSubmit.accept(worldId);
	}

	boolean confirmSpecialWorld(int worldId, List<String> specialTypes)
	{
		final String typeText = String.join(", ", specialTypes);
		final int result = JOptionPane.showConfirmDialog(
			this,
			"世界 " + worldId + " 属于特殊世界（" + typeText + "）。\n是否继续？",
			"确认切换特殊世界",
			JOptionPane.YES_NO_OPTION,
			JOptionPane.WARNING_MESSAGE);
		return result == JOptionPane.YES_OPTION;
	}

	void hopAccepted(int worldId, String message)
	{
		worldField.setText("");
		setSubmissionEnabled(false);
		setStatus(message, false);
		worldField.requestFocusInWindow();
	}

	void hopFinished(String message)
	{
		setSubmissionEnabled(true);
		setStatus(message, false);
		worldField.requestFocusInWindow();
	}

	void cancelSubmission()
	{
		setSubmissionEnabled(true);
		setStatus("已取消换线。", false);
		worldField.requestFocusInWindow();
		worldField.selectAll();
	}

	void showError(String message)
	{
		setSubmissionEnabled(true);
		setStatus(message, true);
		worldField.requestFocusInWindow();
	}

	void showProgress(String message)
	{
		setSubmissionEnabled(false);
		setStatus(message, false);
	}

	void updateBankValue(long totalValue, int qualifyingStacks, int threshold)
	{
		final String formattedTotal = QuantityFormatter.quantityToStackSize(totalValue);
		final String formattedThreshold = QuantityFormatter.quantityToStackSize(threshold);
		bankValueLabel.setText(
			"银行 ≥ " + formattedThreshold + "：" + formattedTotal + " GP（" + qualifyingStacks + " 堆）");
		bankValueLabel.setToolTipText("总价值：" + totalValue + " GP；阈值：" + threshold + " GP");
	}

	void showBankValueUnavailable()
	{
		bankValueLabel.setText("银行总价值：请打开银行以统计");
		bankValueLabel.setToolTipText(null);
	}

	private void setSubmissionEnabled(boolean enabled)
	{
		submissionEnabled = enabled;
		updateHopControls();
	}

	private void updateHopControls()
	{
		worldField.setEnabled(submissionEnabled && !tradeBusy);
		hopButton.setEnabled(submissionEnabled && !tradeBusy);
	}

	private void setStatus(String message, boolean error)
	{
		statusLabel.setText(message);
		statusLabel.setForeground(error ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
	}

	private void placeNextToOwner()
	{
		if (owner == null)
		{
			setLocationRelativeTo(null);
			return;
		}

		final Rectangle ownerBounds = owner.getBounds();
		final GraphicsConfiguration graphicsConfiguration = owner.getGraphicsConfiguration();
		final Rectangle screenBounds = graphicsConfiguration.getBounds();
		final Insets screenInsets = Toolkit.getDefaultToolkit().getScreenInsets(graphicsConfiguration);
		final Rectangle usableBounds = new Rectangle(
			screenBounds.x + screenInsets.left,
			screenBounds.y + screenInsets.top,
			screenBounds.width - screenInsets.left - screenInsets.right,
			screenBounds.height - screenInsets.top - screenInsets.bottom);

		int x = ownerBounds.x + ownerBounds.width + OWNER_GAP;
		if (x + getWidth() > usableBounds.x + usableBounds.width)
		{
			x = ownerBounds.x - getWidth() - OWNER_GAP;
		}
		x = Math.max(usableBounds.x, Math.min(x, usableBounds.x + usableBounds.width - getWidth()));

		int y = ownerBounds.y + 40;
		y = Math.max(usableBounds.y, Math.min(y, usableBounds.y + usableBounds.height - getHeight()));
		setLocation(x, y);
	}
}

