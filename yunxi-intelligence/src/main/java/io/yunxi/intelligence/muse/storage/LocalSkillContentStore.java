package io.yunxi.intelligence.muse.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 本地文件系统实现（开发/standalone 默认）：技能正文就是 {@code <skillDir>/SKILL.md}。
 *
 * <p>cluster 部署不得使用本实现——每实例写各自本地副本会导致自进化结果分叉；
 * 由统一配置 {@code yunxi.file-storage.backend=s3|cos} 切到共享实现。
 */
public class LocalSkillContentStore implements SkillContentStore {

    /** 读本地 SKILL.md；不存在返回 null（调用方回退传入的 initialContent）。 */
    @Override
    public String fetch(String skillName, String skillDir) {
        if (skillDir == null || skillDir.isBlank()) {
            return null;
        }
        try {
            Path file = Path.of(skillDir).resolve("SKILL.md");
            return Files.exists(file) ? Files.readString(file) : null;
        } catch (IOException e) {
            throw new UncheckedIOException("读取本地技能正文失败: " + skillName, e);
        }
    }

    /** 写本地 SKILL.md（与 SkillRefiner.writeAll 现有行为一致）。 */
    @Override
    public void publish(String skillName, String skillDir, String content) {
        if (skillDir == null || skillDir.isBlank()) {
            return;
        }
        try {
            Path dir = Path.of(skillDir);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("SKILL.md"), content);
        } catch (IOException e) {
            throw new UncheckedIOException("写入本地技能正文失败: " + skillName, e);
        }
    }
}
