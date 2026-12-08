package io.yunxi.intelligence.muse.engine;

import io.yunxi.intelligence.muse.config.EvolutionConfig;
import io.yunxi.intelligence.muse.eval.SkillEvaluator;
import io.yunxi.intelligence.muse.model.EvalReport;
import io.yunxi.intelligence.muse.model.EvolveOutcome;
import io.yunxi.intelligence.muse.prune.SkillPruner;
import io.yunxi.intelligence.muse.refine.SkillRefiner;
import io.yunxi.intelligence.muse.storage.SkillContentStore;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 自进化引擎：编排「评估 -> 按失败反馈修补 -> 再评估」闭环，直到测试全过或达到最大迭代次数。
 *
 * <p>这是 MUSE 相对 AgentScope 原生技能管理（只能被动加载/管理技能）最大的差异点：
 * 让技能在测试驱动下自我进化。评估走 {@link SkillEvaluator}（沙箱跑测试），
 * 修补走 {@link SkillRefiner}（LLM + 持久化），均由 AgentScope 提供底座能力。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "yunxi.muse.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class SelfEvolutionEngine {

    /** 技能评估器（沙箱跑测试）。 */
    private final SkillEvaluator evaluator;
    /** 技能修补器（LLM + 持久化）。 */
    private final SkillRefiner refiner;
    /** 技能剪枝器。 */
    private final SkillPruner pruner;
    /** MUSE 自进化配置。 */
    private final EvolutionConfig config;
    /** 技能正文共享存储：入口拉取最新正文、出口发布进化结果（cluster 下为对象存储）。 */
    private final SkillContentStore skillContentStore;

    /** 暴露内部 {@link SkillPruner}，供治理工具（如 {@code SkillPruneTool}）在自进化闭环后触发剪枝。 */
    public SkillPruner getPruner() { return pruner; }

    /**
     * 对一个技能运行自进化闭环。
     *
     * @param skillName       技能名
     * @param skillDir        技能目录（磁盘绝对路径，含 tests/）
     * @param initialContent  初始技能正文；为空时从 skillDir/SKILL.md 读取
     */
    public EvolveOutcome evolve(String skillName, String skillDir, String initialContent) {
        // 入口：优先共享存储的最新正文（cluster 下各实例看到同一版本），无则回退调用方传入或本地磁盘。
        String content = (initialContent == null || initialContent.isBlank())
                ? safeFetch(skillName, skillDir) : initialContent;

        EvolveOutcome outcome = EvolveOutcome.builder().skillName(skillName).build();
        int maxIter = config.getRefine().getMaxIterations();
        boolean stopOnNoProgress = config.getRefine().isStopOnNoProgress();

        String bestContent = content;
        double bestPass = -1.0;

        for (int iter = 1; iter <= maxIter; iter++) {
            EvalReport report = evaluator.evaluate(skillName, skillDir);
            outcome.setIterations(iter);
            outcome.setLastReport(report);

            double passRate = report.getPassRate();
            if (passRate > bestPass) {
                bestPass = passRate;
                bestContent = content;
            }

            if (report.isAllPassed()) {
                outcome.setSucceeded(true);
                outcome.setFinalContent(content);
                log.info("[muse] skill={} 第{}轮全部通过", skillName, iter);
                return outcome;
            }

            if (stopOnNoProgress && passRate <= outcome.getPrevPassRate()) {
                log.info("[muse] skill={} 第{}轮通过率无进展({} vs {}), 提前停止",
                        skillName, iter, passRate, outcome.getPrevPassRate());
                break;
            }
            outcome.setPrevPassRate(passRate);

            content = refiner.refine(skillName, content, report, iter);
            if (!refiner.persist(skillName, content, skillDir)) {
                log.warn("[muse] skill={} 第{}轮保存被演进锁拒绝（其他副本持有），等待下轮重试",
                        skillName, iter);
                break;
            }
        }

        outcome.setSucceeded(bestPass >= 1.0);
        outcome.setFinalContent(bestContent);
        // 出口：把最优正文推回共享存储，供集群其他实例读取（local 实现写回本地目录，行为不变）。
        if (bestContent != null && !bestContent.isBlank()) {
            skillContentStore.publish(skillName, skillDir, bestContent);
        }
        return outcome;
    }

    /** 共享存储拉取；无内容时回退本地磁盘，异常不阻断进化（降级为本地工作副本）。 */
    private String safeFetch(String skillName, String skillDir) {
        try {
            String shared = skillContentStore.fetch(skillName, skillDir);
            return shared == null || shared.isBlank() ? readDiskSkill(skillDir) : shared;
        } catch (RuntimeException e) {
            log.warn("[muse] skill={} 共享存储读取失败，回退本地磁盘: {}", skillName, e.getMessage());
            return readDiskSkill(skillDir);
        }
    }

    /** 从本地磁盘 skillDir/SKILL.md 读取技能正文；读取失败返回空串。 */
    private String readDiskSkill(String skillDir) {
        try {
            return Files.readString(Path.of(skillDir, "SKILL.md"));
        } catch (Exception e) {
            return "";
        }
    }
}
