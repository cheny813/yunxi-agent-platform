package io.yunxi.definition;

/** 可计费 token 类别：价目表按类别记单价（框架事件无 model 身份，不能按 model 计价）。 */
public enum TokenClass {
    /** 输入 token（框架 ChatUsage.inputTokens）。 */
    INPUT,
    /** 输出 token（框架 ChatUsage.outputTokens）。 */
    OUTPUT
}
