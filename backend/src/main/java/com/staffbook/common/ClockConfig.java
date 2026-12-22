package com.staffbook.common;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** "Today" and shift times follow the business time zone, whatever the server is set to. */
@Configuration
class ClockConfig {
  @Bean
  Clock clock(@Value("${app.zone}") ZoneId zone) {
    return Clock.system(zone);
  }
}
