import java.sql.*;
public class SeedUsage {
  public static void main(String[] a) throws Exception {
    Class.forName("org.postgresql.Driver");
    try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:5432/yunxi_agent_platform", "postgres", "postgres");
         PreparedStatement p = c.prepareStatement(
           "INSERT INTO yunxi_usage_ledger (occurred_at, tenant_id, app_id, org_id, site_id, user_id, model_id, request_preview, input_tokens, output_tokens, trace_id, reply_id) VALUES (?,?,?,?,?,?,?,?,?::bigint,?::bigint,?,?)")) {
      String[][] rows = {
        {"2026-12-17T03:00:00Z", "recipe", "yunxi-nutritionist-web", "org-meal-east", "", "user-zhang-01",
         "dashscope:qwen-plus", "帮我看看东区这周的食材消耗和成本分析", "18432", "2210", "tr-sample-001", "rp-001"},
        {"2026-12-17T03:20:00Z", "recipe", "yunxi-nutritionist-web", "", "", "user-zhao-04",
         "dashscope:qwen-flash", "今天的菜单推荐里能加一个低钠选项吗", "5310", "864", "tr-sample-002", "rp-002"},
      };
      for (String[] r : rows) {
        for (int i = 0; i < r.length; i++) p.setString(i + 1, r[i]);
        p.executeUpdate();
        System.out.println("USAGE_INSERTED model=" + r[6]);
      }
    }
  }
}
