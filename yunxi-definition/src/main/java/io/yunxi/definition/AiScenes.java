package io.yunxi.definition;

import java.util.Set;
import java.util.regex.Pattern;

/** 内置 AI 业务场景码与场景码格式约束。 */
public final class AiScenes {

    /** 终端或租户发起的 Agent 对话。 */
    public static final String AGENT_CHAT = "AGENT_CHAT";
    /** 管理端 AI 故障诊断。 */
    public static final String OPS_DIAGNOSIS = "OPS_DIAGNOSIS";
    /** AI 食谱制作/优化辅助。 */
    public static final String RECIPE_COPILOT = "RECIPE_COPILOT";
    /** 经营决策辅助。 */
    public static final String DECISION_ASSIST = "DECISION_ASSIST";
    /** 智能报表生成或解读。 */
    public static final String SMART_REPORT = "SMART_REPORT";

    /** 内置默认场景集合。 */
    public static final Set<String> BUILT_IN = Set.of(
            AGENT_CHAT, OPS_DIAGNOSIS, RECIPE_COPILOT, DECISION_ASSIST, SMART_REPORT);

    /** 场景码合法格式：大写字母开头，后接大写字母/数字/下划线，总长 2-64。 */
    public static final Pattern CODE_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");

    private AiScenes() {
    }

    /** 校验场景码格式是否合法。 */
    public static boolean isValidFormat(String sceneCode) {
        return sceneCode != null && CODE_FORMAT.matcher(sceneCode).matches();
    }
}
