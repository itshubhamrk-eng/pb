package com.staffbook.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpSession;

/**
 * A request whose session cookie counts for nothing. Spring looks for a session on every request, even in a stateless
 * chain, and finding one would keep it alive.
 */
class WithoutSession extends HttpServletRequestWrapper {
  WithoutSession(HttpServletRequest req) {
    super(req);
  }

  @Override
  public HttpSession getSession(boolean create) {
    if (create) throw new IllegalStateException("This request must not have a session");
    return null;
  }

  @Override
  public HttpSession getSession() {
    return getSession(true);
  }

  @Override
  public String getRequestedSessionId() {
    return null;
  }

  @Override
  public boolean isRequestedSessionIdValid() {
    return false;
  }
}
