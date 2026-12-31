package io.yunxi.definition;

/** 用量账本中的触发者类型：终端用户、内部员工或系统后台任务。 */
public enum ActorType {
    /** 外部终端用户。 */
    END_USER,
    /** 公司内部工作人员（如营养师、平台管理员）。 */
    STAFF,
    /** 无自然人直接交互的系统定时或后台任务。 */
    SYSTEM_JOB
}
