package io.yunxi.definition;

/** 身份绑定状态：ACTIVE 参与身份归一解析；DISABLED 视为未绑定（fail-closed 语义）。 */
public enum IdentityLinkStatus {
    /** 参与身份归一解析。 */
    ACTIVE,
    /** 视为未绑定（fail-closed）。 */
    DISABLED
}
