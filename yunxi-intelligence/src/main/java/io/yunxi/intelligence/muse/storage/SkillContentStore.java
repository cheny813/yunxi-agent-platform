package io.yunxi.intelligence.muse.storage;

/**
 * 技能正文的共享存储契约（MUSE 自进化出口/入口）。
 *
 * <p><strong>归属</strong>：技能正文是"文件"，真相源在文件系统——本地磁盘（开发）或 S3 兼容对象存储
 * （华为 OBS / 腾讯 COS / RustFS）。Redis 只存状态/计数，不参与文件存储。
 *
 * <p>MUSE 评估器必须在本地目录跑测试，因此协作模式是"本地工作副本 + 共享真相"：
 * <ul>
 *   <li>进化前 {@link #fetch}：从共享存储拉取最新正文到调用方（可覆盖本地工作副本）；</li>
 *   <li>进化后 {@link #publish}：把最终正文推回共享存储，供集群其他实例读取。</li>
 * </ul>
 * 中间"评估→修补"循环仍读写本地目录，不受影响。
 *
 * <p>实现由统一配置 {@code yunxi.file-storage.backend} 决定：local（dev）/ cos / s3，
 * 全平台共用一个 BaseStore。cluster 部署必须配 s3/cos，否则各实例自进化结果分叉。
 */
public interface SkillContentStore {

    /**
     * 从共享存储拉取技能正文。
     *
     * @param skillName 技能名（含 namespace 隔离信息，由调用方按 tenant 拼接）
     * @param skillDir  本地工作目录（local 实现定位用；S3/COS 实现忽略）
     * @return 正文；不存在返回 null（调用方回退到本地 SKILL.md）
     */
    String fetch(String skillName, String skillDir);

    /**
     * 把技能正文推回共享存储（覆盖式发布，并发写由上层 MUSE 轮次闸门串行化）。
     *
     * @param skillName 技能名
     * @param skillDir  本地工作目录（local 实现定位用；S3/COS 实现忽略）
     * @param content   技能 markdown 正文
     */
    void publish(String skillName, String skillDir, String content);
}
