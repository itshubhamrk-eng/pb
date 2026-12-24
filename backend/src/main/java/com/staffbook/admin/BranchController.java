package com.staffbook.admin;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;
import static com.staffbook.common.Errors.missing;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.web.bind.annotation.*;

/** Branches group staff under a manager and can have their own check-in location. */
@RestController
@RequestMapping("/api/branches")
class BranchController {
  record NewBranch(@NotBlank @Size(max = 40) String name) {}

  record Place(@DecimalMin("-90") @DecimalMax("90") double lat, @DecimalMin("-180") @DecimalMax("180") double lng) {}

  private final Store store;
  private final Audit audit;

  BranchController(Store store, Audit audit) {
    this.store = store;
    this.audit = audit;
  }

  @GetMapping
  List<Store.Branch> list() {
    return store.branches();
  }

  @PostMapping
  void add(@Valid @RequestBody NewBranch b) {
    String name = b.name().trim();
    if (store.branches().stream().anyMatch(x -> x.name().equalsIgnoreCase(name))) throw bad("That branch already exists");
    store.db.sql("INSERT INTO branch (tenant_id, name) VALUES (:tenant, :name)").param("name", name).update();
    audit.log("branch.added", name, "");
  }

  @PutMapping("/{id}/location")
  void locate(@PathVariable long id, @Valid @RequestBody Place p) {
    if (store.db.sql("UPDATE branch SET lat = :lat, lng = :lng WHERE tenant_id = :tenant AND id = :id")
        .param("lat", p.lat()).param("lng", p.lng()).param("id", id).update() == 0) throw missing("Unknown branch");
    audit.log("branch.located", String.valueOf(id), p);
  }

  @DeleteMapping("/{id}")
  void remove(@PathVariable long id) {
    if (store.db.sql("SELECT COUNT(*) FROM staff WHERE tenant_id = :tenant AND branch_id = :id").param("id", id)
        .query(Integer.class).single() > 0)
      throw conflict("Move its staff to another branch first");
    if (store.db.sql("DELETE FROM branch WHERE tenant_id = :tenant AND id = :id").param("id", id).update() == 0)
      throw missing("Unknown branch");
    audit.log("branch.removed", String.valueOf(id), "");
  }
}
