package com.staffbook.identity;

/** Delivers a login code to a phone. Production needs an implementation backed by a real SMS provider. */
public interface SmsSender {
  void sendOtp(String mobile, String code);
}
