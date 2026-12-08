package io.yunxi.definition;

/** 第三方应用凭证状态：ACTIVE 正常验签；GRACE 轮换宽限期旧密钥仍验签；REVOKED 永久拒绝。 */
public enum ApplicationCredentialStatus {
    /** 正常验签。 */
    ACTIVE,
    /** 轮换宽限期：被新密钥替代后仍可验签。 */
    GRACE,
    /** 永久拒绝。 */
    REVOKED
}
