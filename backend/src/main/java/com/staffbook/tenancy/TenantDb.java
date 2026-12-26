package com.staffbook.tenancy;

import java.util.List;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The only way business code reaches the database. The tenant comes from the caller. The returned statement would accept
 * another value for "tenant", so ArchitectureTest fails the build when code outside this package binds it.
 */
@Component
public class TenantDb {
  private final JdbcClient db;
  private final ThreadLocal<Long> job = new ThreadLocal<>();

  TenantDb(JdbcClient db) {
    this.db = db;
  }

  /** Guarded statement with named parameter "tenant" already bound to the caller's tenant. */
  public JdbcClient.StatementSpec sql(String sql) {
    SqlGuard.check(sql);
    return db.sql(sql).param("tenant", tenant());
  }

  /** Fails when there is neither a caller nor a job running for a tenant. */
  public long tenant() {
    Long id = job.get();
    return id != null ? id : Caller.current().tenant();
  }

  /** Redis key for this tenant: "t:&lt;tenantId>:&lt;name>". */
  public String key(String name) {
    return "t:" + tenant() + ":" + name;
  }

  /** For scheduled jobs only, which have no caller. Refused inside a request, so nobody can step into another tenant. */
  public <T> T asTenant(long tenantId, Supplier<T> work) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null || job.get() != null) throw new IllegalStateException("asTenant is for scheduled jobs");
    job.set(tenantId);
    try {
      return work.get();
    } finally {
      job.remove();
    }
  }

  /** Every business, for jobs that go through them with asTenant. */
  public List<Long> tenants() {
    return db.sql("SELECT id FROM tenants ORDER BY id").query(Long.class).list();
  }
}
