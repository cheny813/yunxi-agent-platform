import java.sql.*;
public class DelOldRows {
  public static void main(String[] a) throws Exception {
    Class.forName("org.postgresql.Driver");
    try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:5432/yunxi_agent_platform", "postgres", "postgres");
         Statement s = c.createStatement()) {
      int n = s.executeUpdate("DELETE FROM yunxi_call_identity WHERE app_id='e2e-frag-20261210' AND user_id LIKE 'user-%'");
      System.out.println("DELETED=" + n);
    }
  }
}
