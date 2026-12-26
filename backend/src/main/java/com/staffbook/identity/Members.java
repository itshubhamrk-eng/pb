package com.staffbook.identity;

import com.staffbook.tenancy.Role;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

/** Who belongs to which business, in which role. */
@Component
public class Members {
  public record Membership(long id, long tenantId, long userId, Role role, Long staffId, Set<Long> branchIds,
      String tenantName) {}

  private static final String SELECT = """
      SELECT m.id, m.tenant_id, m.user_id, m.role, m.staff_id, t.name
      FROM memberships m JOIN tenants t ON t.id = m.tenant_id""";

  private final JdbcClient db;

  public Members(JdbcClient db) {
    this.db = db;
  }

  public Optional<Membership> find(long userId, long tenantId) {
    return list(SELECT + " WHERE m.user_id = ? AND m.tenant_id = ?", userId, tenantId).stream().findFirst();
  }

  /** The login of a staff record. */
  public Optional<Membership> ofStaff(long tenantId, long staffId) {
    return list(SELECT + " WHERE m.tenant_id = ? AND m.staff_id = ?", tenantId, staffId).stream().findFirst();
  }

  public List<Membership> ofUser(long userId) {
    return list(SELECT + " WHERE m.user_id = ? ORDER BY t.name, m.id", userId);
  }

  private List<Membership> list(String sql, Object... params) {
    return db.sql(sql).params(params).query((r, i) -> {
      long id = r.getLong(1);
      return new Membership(id, r.getLong(2), r.getLong(3), Role.valueOf(r.getString(4)), r.getObject(5, Long.class),
          new LinkedHashSet<>(db.sql("SELECT branch_id FROM membership_branches WHERE membership_id = ? ORDER BY branch_id")
              .param(id).query(Long.class).list()), r.getString(6));
    }).list();
  }

  public long add(long tenantId, long userId, Role role, Long staffId) {
    var key = new GeneratedKeyHolder();
    db.sql("INSERT INTO memberships (tenant_id, user_id, role, staff_id) VALUES (?, ?, ?, ?)")
        .params(tenantId, userId, role.name(), staffId).update(key);
    return key.getKey().longValue();
  }

  public void setRole(long membershipId, Role role) {
    db.sql("UPDATE memberships SET role = ? WHERE id = ?").params(role.name(), membershipId).update();
  }

  /** Replaces the branches this membership manages. */
  public void setBranches(long membershipId, long tenantId, Set<Long> branchIds) {
    db.sql("DELETE FROM membership_branches WHERE membership_id = ?").param(membershipId).update();
    for (long branch : branchIds) {
      db.sql("INSERT INTO membership_branches (membership_id, tenant_id, branch_id) VALUES (?, ?, ?)")
          .params(membershipId, tenantId, branch).update();
    }
  }

  /** Takes the person out of the business. */
  public void remove(long tenantId, long userId) {
    db.sql("DELETE FROM memberships WHERE tenant_id = ? AND user_id = ?").params(tenantId, userId).update();
    removeIfAlone(userId);
  }

  /** A person who belongs to no business is not kept, unless they are a super admin. */
  public void removeIfAlone(long userId) {
    db.sql("DELETE FROM users WHERE id = ? AND NOT super_admin AND NOT EXISTS (SELECT 1 FROM memberships WHERE user_id = ?)")
        .params(userId, userId).update();
  }
}
