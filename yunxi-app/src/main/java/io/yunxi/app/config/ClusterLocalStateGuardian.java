package io.yunxi.app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 集群本地态启动护栏：cluster 模式下检测仍使用进程内状态的组件并告警。
 *
 * <p>背景：部分 IM 渠道（钉钉/企微/飞书/GitHub/GitLab）的 webhook 幂等表与 access_token 缓存由框架
 * {@code IdempotencyStore}/{@code InMemoryAccessTokenStore} 承载，项目侧无 Redis 实现可替换；
 * 微信 state-store 有 Redis 实现但默认 inmemory。多副本部署时这些本地态会分叉——
 * 同一 webhook 在跨实例重试时可能重复处理，token 缓存各刷各的。
 *
 * <p>本护栏不阻断启动（框架渠道内存态暂无法零成本替换），但在 cluster 模式明确 WARN，
 * 把"静默分叉"变成"可观测的已知限制"；运维可通过 {@code yunxi.im.weixin.state-store=redis} 消除微信分叉。
 * 若将来框架暴露幂等/token 存储扩展点，在此处升级为 fail-fast。
 */
@Component
public class ClusterLocalStateGuardian implements ApplicationRunner {

    /** 本地态告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(ClusterLocalStateGuardian.class);

    /** 部署形态：cluster 时才检查。 */
    private final String clusterMode;
    /** 微信 state-store 实现：redis 才跨实例共享。 */
    private final String weixinStateStore;
    /** 技能仓库是否启用 JDBC 共享后端（默认关闭时各实例写本地 SKILL.md 副本）。 */
    private final boolean skillJdbcEnabled;

    /** 注入部署形态、微信 state-store 实现与技能 JDBC 开关构造护栏。 */
    public ClusterLocalStateGuardian(
            @Value("${yunxi.cluster.mode:standalone}") String clusterMode,
            @Value("${yunxi.im.weixin.state-store:inmemory}") String weixinStateStore,
            @Value("${yunxi.skill.jdbc.enabled:false}") boolean skillJdbcEnabled) {
        this.clusterMode = clusterMode;
        this.weixinStateStore = weixinStateStore;
        this.skillJdbcEnabled = skillJdbcEnabled;
    }

    /** 启动后检查：cluster 模式对进程内渠道态/技能副本逐项告警（不阻断启动）。 */
    @Override
    public void run(ApplicationArguments args) {
        if (!"cluster".equalsIgnoreCase(clusterMode)) {
            return;
        }
        if (!"redis".equalsIgnoreCase(weixinStateStore)) {
            log.warn("[ClusterGuard] cluster 模式下微信渠道 state-store={}（进程内）："
                            + "cursor/lease/inbox 按实例分裂，多副本会重复处理消息；"
                            + "请设 yunxi.im.weixin.state-store=redis（RedisWeixinStateStore 已提供）。",
                    weixinStateStore);
        }
        log.warn("[ClusterGuard] 钉钉/企业微信/飞书/GitHub/GitLab 的 webhook 幂等表与 token 缓存当前为框架进程内实现，"
                + "多副本下跨实例重试可能重复处理；请在渠道侧保证回调固定路由到同一实例，"
                + "或等待框架暴露共享存储扩展点后接入 Redis。");
        if (!skillJdbcEnabled) {
            log.warn("[ClusterGuard] 技能仓库 JDBC 共享后端未启用（yunxi.skill.jdbc.enabled=false）："
                    + "SkillRefiner 修补的 SKILL.md 双写到本实例本地文件，集群下各副本写回不同步，"
                    + "重启/迁移后读取到旧副本；请配置 yunxi.skill.jdbc.enabled=true + JdbcProperties 指向共享库。");
        }
    }
}
