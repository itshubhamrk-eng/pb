package com.staffbook.admin;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class SettingsController {
  record Rules(@Min(0) @Max(100_000) int lateFine, @Min(10) @Max(100_000) int radius,
      @Min(1) @Max(3650) int selfieDays, @Min(0) @Max(366) int leaveDays) {}

  record Shop(@DecimalMin("-90") @DecimalMax("90") double lat, @DecimalMin("-180") @DecimalMax("180") double lng) {}

  private final Store store;
  private final Audit audit;

  SettingsController(Store store, Audit audit) {
    this.store = store;
    this.audit = audit;
  }

  @GetMapping("/settings")
  Store.Settings settings() {
    return store.settings();
  }

  @PutMapping("/settings")
  void rules(@Valid @RequestBody Rules r) {
    var before = store.settings();
    store.db.sql("UPDATE settings SET late_fine = ?, radius = ?, selfie_days = ?, leave_days = ? WHERE id = 1")
        .params(r.lateFine(), r.radius(), r.selfieDays(), r.leaveDays()).update();
    store.changed();
    audit.log("settings.changed", "rules", r + ", before " + before);
  }

  @PutMapping("/settings/shop")
  void shop(@Valid @RequestBody Shop s) {
    store.db.sql("UPDATE settings SET shop_lat = ?, shop_lng = ? WHERE id = 1").params(s.lat(), s.lng()).update();
    audit.log("settings.changed", "shop location", s);
  }

  @GetMapping("/audit")
  List<Map<String, Object>> history() {
    return audit.latest();
  }
}
