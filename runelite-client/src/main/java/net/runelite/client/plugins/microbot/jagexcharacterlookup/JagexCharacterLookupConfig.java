package net.runelite.client.plugins.microbot.jagexcharacterlookup;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(JagexCharacterLookupConfig.GROUP)
public interface JagexCharacterLookupConfig extends Config
{
	String GROUP = "jagexcharacterlookup";

	@ConfigItem(
		keyName = "sessionTokens",
		name = "账号列表",
		description = "<html>每行 sessionId----characterId，也支持真实 Tab 分隔。<br>"
			+ "忽略空行；按顺序查名并登录世界 361。<br>"
			+ "成功后退出并测试下一条，全部完成后汇总；修改后重新启用。<br>"
			+ "先退出到登录界面；限流、状态不明或退出超时会停止本轮。<br>"
			+ "输入随当前配置保存；日志只显示行号和查询结果。</html>",
		position = 0
	)
	default String sessionTokens()
	{
		// Keep "token" in the key so ConfigManager redacts this multiline field in logs.
		return "";
	}
}
