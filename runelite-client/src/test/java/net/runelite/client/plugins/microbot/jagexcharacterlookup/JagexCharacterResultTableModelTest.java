package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class JagexCharacterResultTableModelTest
{
	private final JagexCharacterResultTableModel model = new JagexCharacterResultTableModel();

	@Test
	public void rejectedIdentityCannotKeepAPreviousProgressIndex()
	{
		JagexCharacterResultTableModel model = new JagexCharacterResultTableModel();
		model.reset(JagexCharacterInput.parse("账号----example-session----1"));
		model.apply(new JagexCharacterResult(0, "登录中", 10, false));
		model.apply(new JagexCharacterResult(0, "登录后角色与输入账号不一致", null, true));
		assertEquals("—", model.getValueAt(0, 3));
	}

	@Test
	public void repeatedLabelsAndOutOfOrderResultsRetainTheirOwnLoginIndex()
	{
		model.reset(JagexCharacterInput.parse("账号一----sample-session-a----42\n账号一\tsample-session-b\t43"));
		assertEquals(2, model.getRowCount());
		assertEquals(4, model.getColumnCount());
		assertEquals("账号", model.getColumnName(0));
		assertEquals("角色名", model.getColumnName(1));
		assertEquals("结果", model.getColumnName(2));
		assertEquals("loginIndex", model.getColumnName(3));
		assertEquals("—", model.getValueAt(0, 1));
		assertEquals("等待查询", model.getValueAt(0, 2));
		assertEquals("—", model.getValueAt(0, 3));
		model.apply(new JagexCharacterResult(1, "角色乙", "封停", 14, true));
		model.apply(new JagexCharacterResult(0, "角色甲", "登录成功", 0, true));
		assertEquals(2, model.completedCount());
		assertEquals("账号一----角色甲----登录成功----0" + System.lineSeparator() + "账号一----角色乙----封停----14", model.exportText());
		assertFalse(model.exportText().contains("sample-session"));
	}

	@Test
	public void invalidRowsShowOnlyOriginalLineNumber()
	{
		model.reset(JagexCharacterInput.parse("\n原文----sample-session----extra----2\n原文----sample-session----0"));
		assertEquals(2, model.invalidCount());
		assertEquals(2, model.completedCount());
		assertEquals("第 2 行", model.getValueAt(0, 0));
		assertEquals("格式错误", model.getValueAt(0, 2));
		assertFalse(model.exportText().contains("sample-session"));
		assertFalse(model.exportText().contains("原文"));
	}

	@Test
	public void stopPreservesTerminalResultsAndTheLastObservedIndex()
	{
		model.reset(JagexCharacterInput.parse("甲----sample-session-a----3\n乙----sample-session-b----4\n丙----bad"));
		model.apply(new JagexCharacterResult(0, "登录成功", 5, true));
		model.apply(new JagexCharacterResult(1, "正在查询", 0, false));
		assertEquals(2, model.completedCount());
		model.stopPending("已停止");
		model.apply(new JagexCharacterResult(1, "迟到结果", 8, true));
		model.apply(new JagexCharacterResult(99, "无效行", 8, true));
		model.stopPending("再次停止");
		assertEquals("登录成功", model.getValueAt(0, 2));
		assertEquals("5", model.getValueAt(0, 3));
		assertEquals("已停止", model.getValueAt(1, 2));
		assertEquals("0", model.getValueAt(1, 3));
		assertEquals("格式错误", model.getValueAt(2, 2));
		assertEquals(3, model.completedCount());
	}

	@Test
	public void finalUpdateKeepsExplicitLatestIndexAndResetClearsIt()
	{
		model.reset(JagexCharacterInput.parse("甲----sample-session----3"));
		model.apply(new JagexCharacterResult(0, "登录中", 9, false));
		model.apply(new JagexCharacterResult(0, "查询超时", 9, true));
		assertEquals("9", model.getValueAt(0, 3));
		model.reset(JagexCharacterInput.parse("乙----different-session----4"));
		assertEquals("—", model.getValueAt(0, 3));
		assertEquals(0, model.completedCount());
	}
	@Test
	public void resolvedRoleNameSurvivesLaterUpdatesAndResetClearsIt()
	{
		model.reset(JagexCharacterInput.parse("甲----sample-session-a----1\n乙----sample-session-b----2"));
		model.apply(new JagexCharacterResult(0, "First Character", "登录中", null, false));
		model.apply(new JagexCharacterResult(0, "正常", 9, true));
		model.apply(new JagexCharacterResult(1, "会话失效", null, true));
		assertEquals("First Character", model.getValueAt(0, 1));
		assertEquals("—", model.getValueAt(1, 1));
		assertEquals("甲----First Character----正常----9" + System.lineSeparator()
			+ "乙----—----会话失效----—", model.exportText());
		model.reset(JagexCharacterInput.parse("甲----new-session----3"));
		assertEquals("—", model.getValueAt(0, 1));
		assertEquals("—", model.getValueAt(0, 3));
	}

	@Test
	public void roleNameCannotAddAnotherLineOrColumnToCopiedResults()
	{
		model.reset(JagexCharacterInput.parse("甲----sample-session----1"));
		model.apply(new JagexCharacterResult(0, "First\nCharacter\tName", "正常", 9, true));
		assertEquals("甲----First Character Name----正常----9", model.exportText());
	}

}
