package com.contentaiops.platform.domain.asset;

import java.util.UUID;

/**
 * 个人文件夹只整理当前账号的目录，不改变资产内容、许可和访问范围。
 * @param id 个人文件夹标识
 * @param name 同一空间和账号内唯一的名称
 * @param lockVersion 改名和删除时的配置版本
 */
public record AssetFolder(UUID id, String name, long lockVersion) {
    /** 保留目录内置入口，禁止空白和控制字符。 */
    public static String normalize(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.length() > 64 || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("请输入 1 到 64 个字符的文件夹名称");
        if (value.equals("全部内容") || value.equals("我创建的") || value.equals("未归类"))
            throw new IllegalArgumentException("此名称已用于内容库筛选，请更换名称");
        return value;
    }
}
