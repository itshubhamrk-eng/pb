package com.staffbook.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth/otp")
class OtpController {
  record OtpRequest(String mobile) {}

  private final OtpService otp;

  OtpController(OtpService otp) {
    this.otp = otp;
  }

  /** The same empty answer whether or not anyone has this number. */
  @PostMapping("/request")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void request(@RequestBody OtpRequest body, HttpServletRequest req) {
    // The address of the connection; behind a proxy, server.forward-headers-strategy makes it the client's.
    otp.request(body.mobile(), req.getRemoteAddr());
  }
}
