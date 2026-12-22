# StaffBook

Staff attendance and payroll: Angular frontend, Java (Spring Boot) backend, MySQL database, Redis.

Needs Java 21, Maven, Node, MySQL 8.4 and Redis (`MYSQL_HOME` if MySQL is not the Homebrew 8.4 install).

    ./run.sh start   # http://localhost:8080
    ./run.sh test    # backend tests, uses the separate staffbook_test database
    ./run.sh stop    # stops the private MySQL and Redis (stop the app with Ctrl+C first)

## Features

- Employees: details, shift, login, mark as left (history kept).
- Work time: shifts, weekly off, holidays, check-in and check-out, hours, late and half day, corrections with a reason.
- Salary: monthly, daily and hourly pay, overtime, late fine, advances. Monthly pay is limited to days employed in the month someone joins or leaves.
- Salary changes from a chosen month, with history. Bonus and deduction entries with a reason. A month is draft, then finalised (can be reopened), then paid (locked). Payslip PDFs once finalised.
- History of changes, under Settings.
- Times follow `APP_ZONE` (default `Asia/Kolkata`).

## Notes

- MySQL runs on port 33307 and Redis on 63800, both only on this computer. Data and generated passwords are in `data/`.
- `data/backups/` holds SQL dumps: hourly (last 48) and daily (last 30), taken while the app runs.
  To restore one, stop the app, keep MySQL running and load the file into the `staffbook` database with the `mysql` client.
- `old-node/` is the earlier Node version, no longer used.
