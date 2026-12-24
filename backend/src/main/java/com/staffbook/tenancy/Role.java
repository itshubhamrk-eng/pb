package com.staffbook.tenancy;

/** SUPER_ADMIN is a flag on the user; the other three are the role of a membership in one business. */
public enum Role {
  SUPER_ADMIN, OWNER, MANAGER, STAFF;

  /** The roles the URL rules see. A manager is still a staff member. */
  public String[] grants() {
    return this == MANAGER ? new String[] {"STAFF", "MANAGER"} : new String[] {name()};
  }
}
