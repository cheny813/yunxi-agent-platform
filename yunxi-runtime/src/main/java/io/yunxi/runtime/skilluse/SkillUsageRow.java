package io.yunxi.runtime.skilluse;

import java.sql.Timestamp;

/** mapper 查询结果的承载对象（避开 map 键大小写差异）。 */
public class SkillUsageRow {
    /** 技能名。 */
    private String skill;
    /** 使用事件总数（VIEW + USE）。 */
    private long useCount;
    /** user_id 非空的去重用户数。 */
    private int distinctUsers;
    /** 最近一次使用时间。 */
    private Timestamp lastUsedAt;

    /** 返回技能名。 */
    public String getSkill() { return skill; }
    /** 设置技能名。 */
    public void setSkill(String skill) { this.skill = skill; }
    /** 返回使用事件总数。 */
    public long getUseCount() { return useCount; }
    /** 设置使用事件总数。 */
    public void setUseCount(long useCount) { this.useCount = useCount; }
    /** 返回去重用户数。 */
    public int getDistinctUsers() { return distinctUsers; }
    /** 设置去重用户数。 */
    public void setDistinctUsers(int distinctUsers) { this.distinctUsers = distinctUsers; }
    /** 返回最近一次使用时间。 */
    public Timestamp getLastUsedAt() { return lastUsedAt; }
    /** 设置最近一次使用时间。 */
    public void setLastUsedAt(Timestamp lastUsedAt) { this.lastUsedAt = lastUsedAt; }
}
