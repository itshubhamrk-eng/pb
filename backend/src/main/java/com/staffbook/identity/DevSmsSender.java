package com.staffbook.identity;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** LOCAL DEVELOPMENT ONLY: writes the code to the server log. Bean exists only when app.mode=dev. */
@Component
@ConditionalOnProperty(name = "app.mode", havingValue = "dev", matchIfMissing = true)
class DevSmsSender implements SmsSender {
  private static final Logger LOG = LoggerFactory.getLogger(DevSmsSender.class);
  private static final int KEPT = 100;

  /** The last codes as {mobile, code}, for tests. */
  final List<String[]> sent = new CopyOnWriteArrayList<>();

  @Override
  public void sendOtp(String mobile, String code) {
    sent.add(new String[] {mobile, code});
    if (sent.size() > KEPT) sent.removeFirst();
    LOG.warn("DEV ONLY - OTP for ******{}: {}", mobile.substring(mobile.length() - 4), code);
  }
}
